package dev.dimension.flare.feature.agent.runtime

import ai.koog.http.client.KoogHttpClient
import ai.koog.prompt.executor.llms.MultiLLMPromptExecutor
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.params.LLMParams
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datastore.model.AgentOpenAIApi
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.feature.agent.common.AgentConfigurationException
import io.ktor.http.Url
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okio.ByteString.Companion.encodeUtf8

internal class AiConfigKoogBridge {
    private val lastSuccessfulEndpoint = MutableStateFlow<Pair<AppSettings.AiConfig.Type.OpenAI, OpenAIEndpoint>?>(null)

    fun availability(aiConfig: AppSettings.AiConfig): AgentAvailability =
        when (val type = aiConfig.effectiveAgentType) {
            AppSettings.AiConfig.Type.OnDevice -> {
                AgentAvailability.Unavailable(AgentAvailability.Reason.OnDeviceAiUnsupported)
            }

            is AppSettings.AiConfig.Type.OpenAI -> {
                when {
                    type.serverUrl.isBlank() -> {
                        AgentAvailability.Unavailable(AgentAvailability.Reason.MissingOpenAIEndpoint)
                    }

                    type.model.isBlank() -> {
                        AgentAvailability.Unavailable(AgentAvailability.Reason.MissingOpenAIModel)
                    }

                    else -> {
                        AgentAvailability.Available
                    }
                }
            }
        }

    fun createRuntime(
        aiConfig: AppSettings.AiConfig,
        httpClientFactory: KoogHttpClient.Factory,
        retryToolCalls: List<Message.Assistant> = emptyList(),
    ): FlareAgentRuntime? {
        if (availability(aiConfig) != AgentAvailability.Available) {
            return null
        }

        val openAIConfig = aiConfig.effectiveAgentType as? AppSettings.AiConfig.Type.OpenAI ?: return null
        val baseUrl = openAIConfig.serverUrl.trimEnd('/')
        val headerScope =
            openAIConfig.customHeaders.sortedBy { it.name.lowercase() }.flatMap { (name, value) ->
                listOf(name.lowercase(), value)
            }
        val scope =
            JsonPrimitive(
                (listOf(baseUrl, openAIConfig.model, openAIConfig.apiKey) + headerScope)
                    .joinToString("\u0000")
                    .encodeUtf8()
                    .sha256()
                    .hex(),
            )
        val explicitEndpoint =
            when (aiConfig.agentOpenAIApi) {
                AgentOpenAIApi.Auto -> null
                AgentOpenAIApi.Responses -> OpenAIEndpoint.Responses
                AgentOpenAIApi.ChatCompletions -> OpenAIEndpoint.Completions
            }
        val retryEndpoint =
            retryToolCalls.lastOrNull()?.let { call ->
                listOf(OpenAIEndpoint.Responses, OpenAIEndpoint.Completions)
                    .firstOrNull { call.metaInfo.metadata?.containsKey(it.scopeKey) == true }
                    ?: throw AgentConfigurationException(
                        "The original API connection for this turn's completed tools could not be verified. Send a new message to continue.",
                    )
            }
        if (retryEndpoint != null &&
            (
                (explicitEndpoint != null && explicitEndpoint != retryEndpoint) ||
                    retryToolCalls.any { it.metaInfo.metadata?.get(retryEndpoint.scopeKey) != scope }
            )
        ) {
            val apiName = if (retryEndpoint == OpenAIEndpoint.Responses) "Responses" else "Chat Completions"
            throw AgentConfigurationException(
                "This turn has completed tool results. Restore its API server, credentials, model, and $apiName protocol, or send a new message.",
            )
        }
        // shortcut: Koog forces Chat Completions on Azure OpenAI, revisit when its client supports Azure Responses.
        val azure = "openai.azure.com" in baseUrl
        if (azure && (explicitEndpoint ?: retryEndpoint) == OpenAIEndpoint.Responses) {
            throw AgentConfigurationException("This Azure connection uses Chat Completions. Select Auto or Chat Completions.")
        }
        val pinnedEndpoint = explicitEndpoint ?: retryEndpoint ?: OpenAIEndpoint.Completions.takeIf { azure }
        val contextWindow =
            openAIConfig.contextWindow?.also { require(it >= 1_024) { "Context window must be at least 1024 tokens" } }?.toLong()
                ?: OPENAI_MODEL_CONTEXT_LENGTHS[openAIConfig.model]
        val extraBody = openAIConfig.extraBody.takeIf { it.isNotBlank() }?.let { JSON.parseToJsonElement(it).jsonObject }
        val params =
            LLMParams(
                additionalProperties =
                    buildJsonObject {
                        extraBody
                            ?.filterKeys { it !in AGENT_REQUEST_FIELDS }
                            ?.forEach { (key, value) -> put(key, value) }
                        openAIConfig.reasoningEffort
                            .takeIf { it.isNotBlank() }
                            ?.let { put("reasoning_effort", it) }
                    },
            )
        val preferredEndpoint =
            lastSuccessfulEndpoint.value?.takeIf { it.first == openAIConfig }?.second
                ?: if (runCatching { Url(baseUrl).host.equals("api.openai.com", ignoreCase = true) }.getOrDefault(false)) {
                    OpenAIEndpoint.Responses
                } else {
                    OpenAIEndpoint.Completions
                }
        val client =
            AgentOpenAIClient(
                apiKey = openAIConfig.apiKey,
                customHeaders = openAIConfig.customHeaders,
                baseUrl = baseUrl,
                httpClientFactory = httpClientFactory,
                scope = scope,
                preferredEndpoint = preferredEndpoint,
                pinnedEndpoint = pinnedEndpoint,
            ) {
                if (explicitEndpoint == null) lastSuccessfulEndpoint.value = openAIConfig to it
            }
        val model =
            LLModel(
                provider = LLMProvider.OpenAI,
                id = openAIConfig.model,
                capabilities =
                    listOf(
                        LLMCapability.Completion,
                        LLMCapability.OpenAIEndpoint.Completions,
                        LLMCapability.Temperature,
                        LLMCapability.Tools,
                        LLMCapability.ToolChoice,
                        LLMCapability.Vision.Image,
                    ),
                contextLength = contextWindow,
            )

        return FlareAgentRuntime(
            promptExecutor = MultiLLMPromptExecutor(client),
            model = model,
            params = params,
        )
    }

    private companion object {
        // The agent owns conversation history, tool selection and response transport.
        val AGENT_REQUEST_FIELDS = setOf("model", "messages", "tools", "tool_choice", "stream", "stream_options", "n")

        // Context lengths mirrored from moe.tlaster.koog:prompt-executor-openai-client:1.3.0 OpenAIModels.models.
        val OPENAI_MODEL_CONTEXT_LENGTHS =
            mapOf(
                "gpt-4o" to 128_000L,
                "gpt-4o-mini" to 128_000L,
                "gpt-4.1" to 1_047_576L,
                "gpt-4.1-nano" to 1_047_576L,
                "gpt-4.1-mini" to 1_047_576L,
                "o1" to 200_000L,
                "o3" to 200_000L,
                "o3-mini" to 200_000L,
                "o4-mini" to 200_000L,
                "gpt-5" to 400_000L,
                "gpt-5-mini" to 400_000L,
                "gpt-5-nano" to 400_000L,
                "gpt-5-codex" to 400_000L,
                "gpt-5-pro" to 400_000L,
                "gpt-5.1" to 400_000L,
                "gpt-5.1-codex" to 400_000L,
                "gpt-5.1-codex-max" to 400_000L,
                "gpt-5.2" to 400_000L,
                "gpt-5.2-pro" to 400_000L,
                "gpt-5.2-codex" to 400_000L,
                "gpt-5.3-codex" to 400_000L,
                "gpt-5.4" to 1_050_000L,
                "gpt-5.4-mini" to 400_000L,
                "gpt-5.4-nano" to 400_000L,
                "gpt-5.4-pro" to 1_050_000L,
                "gpt-5.5" to 1_050_000L,
                "gpt-5.5-pro" to 1_050_000L,
                "gpt-5.6-sol" to 1_050_000L,
                "gpt-5.6-terra" to 1_050_000L,
                "gpt-5.6-luna" to 1_050_000L,
                "gpt-audio" to 128_000L,
                "gpt-4o-mini-audio-preview" to 128_000L,
                "gpt-4o-audio-preview" to 128_000L,
                "text-embedding-3-small" to 8_191L,
                "text-embedding-3-large" to 8_191L,
                "text-embedding-ada-002" to 8_191L,
                "omni-moderation-latest" to 32_768L,
            )
    }
}
