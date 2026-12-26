package dev.dimension.flare.feature.agent.runtime

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import ai.koog.http.client.KoogHttpClientException
import ai.koog.http.client.ktor.KtorKoogHttpClient
import ai.koog.prompt.Prompt
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMCapability.OpenAIEndpoint
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.AttachmentContent
import ai.koog.prompt.message.AttachmentSource
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import dev.dimension.flare.data.datastore.model.AiRequestHeader
import dev.dimension.flare.data.datastore.model.AppSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentOpenAIClientProtocolTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val testModel =
        LLModel(
            provider = LLMProvider.OpenAI,
            id = "test-model",
            capabilities = listOf(LLMCapability.Completion, LLMCapability.Tools, LLMCapability.Vision.Image),
        )

    @Test
    fun chatCompletionsSerializesMessagesImagesToolSchemasAndParsesReasoningAndUsage() =
        runTest {
            lateinit var capturedBody: JsonObject
            lateinit var capturedPath: String
            val engine =
                MockEngine { request ->
                    capturedPath = request.url.encodedPath
                    capturedBody = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    respond(
                        """
                        {
                          "id": "chatcmpl-1",
                          "object": "chat.completion",
                          "model": "test-model",
                          "choices": [{
                            "index": 0,
                            "message": {
                              "role": "assistant",
                              "reasoning_content": "Let me check",
                              "content": "Working on it",
                              "tool_calls": [{
                                "id": "call-2",
                                "type": "function",
                                "function": {"name": "lookup", "arguments": "{\"q\":\"flare\"}"}
                              }]
                            },
                            "finish_reason": "tool_calls"
                          }],
                          "usage": {"prompt_tokens": 11, "completion_tokens": 7, "total_tokens": 18}
                        }
                        """.trimIndent(),
                        headers = jsonHeaders,
                    )
                }
            val inlineImage =
                AttachmentSource.Image(
                    content = AttachmentContent.Binary.Bytes(byteArrayOf(1, 2, 3)),
                    format = "png",
                    mimeType = "image/png",
                )
            val tool = richSchemaTool()
            val prompt =
                Prompt.build(
                    "chat-proto",
                    params =
                        LLMParams(
                            temperature = 0.3,
                            maxTokens = 256,
                            toolChoice = LLMParams.ToolChoice.Named("lookup"),
                            additionalProperties =
                                buildJsonObject {
                                    put("reasoning_effort", "medium")
                                    put("seed", 42)
                                    put("model", "ignored-override")
                                    put("stream", true)
                                    put("max_tokens", 999)
                                },
                        ),
                ) {
                    system("Be concise")
                    user {
                        text("Inspect these images")
                        image("https://images.example/photo.jpg")
                        image(inlineImage)
                    }
                    assistant("Thinking...")
                    user {
                        toolResult(
                            MessagePart.Tool.Result(
                                id = "call-1",
                                tool = "lookup",
                                parts =
                                    listOf(
                                        MessagePart.Text("Found image"),
                                        MessagePart.Attachment(inlineImage),
                                    ),
                            ),
                        )
                    }
                }
            HttpClient(engine).use { http ->
                val client =
                    AgentOpenAIClient(
                        apiKey = "secret-key",
                        customHeaders = emptyList(),
                        baseUrl = "https://gateway.example/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("scope-a"),
                        preferredEndpoint = OpenAIEndpoint.Completions,
                        pinnedEndpoint = OpenAIEndpoint.Completions,
                        confirmEndpoint = {},
                    )
                try {
                    val reply = client.execute(prompt, testModel, listOf(tool))
                    assertEquals("/v1/chat/completions", capturedPath)
                    assertEquals("test-model", capturedBody["model"]?.jsonPrimitive?.content)
                    assertEquals("medium", capturedBody["reasoning_effort"]?.jsonPrimitive?.content)
                    assertEquals(42, capturedBody["seed"]?.jsonPrimitive?.int)
                    assertEquals(0.3, capturedBody["temperature"]?.jsonPrimitive?.content?.toDouble())
                    assertEquals(256, capturedBody["max_completion_tokens"]?.jsonPrimitive?.int)
                    assertFalse("max_tokens" in capturedBody)
                    assertFalse("stream" in capturedBody)
                    assertEquals(
                        "lookup",
                        capturedBody["tool_choice"]
                            ?.jsonObject
                            ?.get("function")
                            ?.jsonObject
                            ?.get("name")
                            ?.jsonPrimitive
                            ?.content,
                    )

                    val messages = capturedBody.getValue("messages").jsonArray.map { it.jsonObject }
                    assertEquals("system", messages[0]["role"]?.jsonPrimitive?.content)
                    assertEquals("Be concise", messages[0]["content"]?.jsonPrimitive?.content)
                    val userParts = messages[1].getValue("content").jsonArray.map { it.jsonObject }
                    assertEquals("text", userParts[0]["type"]?.jsonPrimitive?.content)
                    assertEquals(
                        "https://images.example/photo.jpg",
                        userParts[1]["image_url"]
                            ?.jsonObject
                            ?.get("url")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "data:image/png;base64,AQID",
                        userParts[2]["image_url"]
                            ?.jsonObject
                            ?.get("url")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals("assistant", messages[2]["role"]?.jsonPrimitive?.content)
                    assertEquals("tool", messages[3]["role"]?.jsonPrimitive?.content)
                    assertEquals("call-1", messages[3]["tool_call_id"]?.jsonPrimitive?.content)
                    assertEquals("Found image", messages[3]["content"]?.jsonPrimitive?.content)
                    assertEquals("user", messages[4]["role"]?.jsonPrimitive?.content)
                    assertEquals(
                        "data:image/png;base64,AQID",
                        messages[4]
                            .getValue("content")
                            .jsonArray
                            .single()
                            .jsonObject["image_url"]
                            ?.jsonObject
                            ?.get("url")
                            ?.jsonPrimitive
                            ?.content,
                    )

                    val parameters =
                        capturedBody
                            .getValue("tools")
                            .jsonArray
                            .single()
                            .jsonObject
                            .getValue("function")
                            .jsonObject
                            .getValue("parameters")
                            .jsonObject
                    assertEquals("object", parameters["type"]?.jsonPrimitive?.content)
                    val properties = parameters.getValue("properties").jsonObject
                    assertEquals(
                        "string",
                        properties["s"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "integer",
                        properties["i"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "number",
                        properties["f"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "boolean",
                        properties["b"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "null",
                        properties["n"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        listOf("a", "b"),
                        properties["e"]
                            ?.jsonObject
                            ?.get("enum")
                            ?.jsonArray
                            ?.map { it.jsonPrimitive.content },
                    )
                    assertEquals(
                        "array",
                        properties["l"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    val objSchema = properties["o"]?.jsonObject
                    assertEquals("false", objSchema?.get("additionalProperties")?.jsonPrimitive?.content)
                    assertEquals(
                        2,
                        properties["u"]
                            ?.jsonObject
                            ?.get("anyOf")
                            ?.jsonArray
                            ?.size,
                    )

                    assertEquals(
                        listOf("Let me check"),
                        reply.parts
                            .filterIsInstance<MessagePart.Reasoning>()
                            .single()
                            .content,
                    )
                    assertEquals("Working on it", reply.textContent())
                    val call = reply.parts.filterIsInstance<MessagePart.Tool.Call>().single()
                    assertEquals("call-2", call.id)
                    assertEquals("lookup", call.tool)
                    assertEquals("""{"q":"flare"}""", call.args)
                    assertEquals("tool_calls", reply.finishReason)
                    assertEquals(11, reply.metaInfo.inputTokensCount)
                    assertEquals(7, reply.metaInfo.outputTokensCount)
                    assertEquals(18, reply.metaInfo.totalTokensCount)
                    assertNotNull(reply.rawResponse)
                    assertEquals(JsonPrimitive("scope-a"), reply.metaInfo.metadata?.get(OpenAIEndpoint.Completions.scopeKey))
                } finally {
                    client.close()
                }
            }
        }

    @Test
    fun responsesRoundTripsReasoningAcrossSameScopeAndStripsAcrossScopeChange() =
        runTest {
            val capturedBodies = mutableListOf<JsonObject>()
            var callNumber = 0
            val engine =
                MockEngine { request ->
                    assertEquals("/v1/responses", request.url.encodedPath)
                    capturedBodies += Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    callNumber++
                    val output =
                        if (callNumber == 1) {
                            """
                            [
                              {"type":"reasoning","id":"rs_1","encrypted_content":"enc_1","summary":[{"type":"summary_text","text":"Checking"}]},
                              {"type":"message","id":"msg_1","role":"assistant","phase":"commentary","status":"completed",
                               "content":[{"type":"output_text","text":"One moment","annotations":[]}]},
                              {"type":"function_call","id":"fc_1","call_id":"call_1","name":"echo","arguments":"{\"text\":\"hi\"}","status":"completed"}
                            ]
                            """.trimIndent()
                        } else {
                            """
                            [
                              {"type":"message","id":"msg_2","role":"assistant","status":"completed",
                               "content":[{"type":"output_text","text":"All set","annotations":[]}]}
                            ]
                            """.trimIndent()
                        }
                    respond(
                        """{"id":"resp_$callNumber","status":"completed","model":"test-model","output":$output,"usage":{"input_tokens":10,"output_tokens":5,"total_tokens":15}}""",
                        headers = jsonHeaders,
                    )
                }
            val params =
                LLMParams(
                    temperature = 0.7,
                    toolChoice = LLMParams.ToolChoice.Named("echo"),
                    additionalProperties =
                        buildJsonObject {
                            put("reasoning_effort", "high")
                            put("top_p", 0.9)
                            put("max_completion_tokens", 512)
                            put(
                                "include",
                                JsonArray(
                                    listOf(
                                        JsonPrimitive("message.output_text.logprobs"),
                                        JsonPrimitive("reasoning.encrypted_content"),
                                    ),
                                ),
                            )
                        },
                )
            val tool =
                ToolDescriptor(
                    name = "echo",
                    description = "Echo text",
                    requiredParameters = listOf(ToolParameterDescriptor("text", "Text", ToolParameterType.String)),
                )
            HttpClient(engine).use { http ->
                val sameScopeClient =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = emptyList(),
                        baseUrl = "https://api.openai.com/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("scope-1"),
                        preferredEndpoint = OpenAIEndpoint.Responses,
                        pinnedEndpoint = OpenAIEndpoint.Responses,
                        confirmEndpoint = {},
                    )
                val differentScopeClient =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = emptyList(),
                        baseUrl = "https://api.openai.com/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("scope-2"),
                        preferredEndpoint = OpenAIEndpoint.Responses,
                        pinnedEndpoint = OpenAIEndpoint.Responses,
                        confirmEndpoint = {},
                    )
                try {
                    val firstPrompt =
                        Prompt.build("resp-1", params = params) {
                            system("Sys")
                            user("Say hi")
                        }
                    val firstReply = sameScopeClient.execute(firstPrompt, testModel, listOf(tool))
                    val reasoning = firstReply.parts.filterIsInstance<MessagePart.Reasoning>().single()
                    assertEquals("rs_1", reasoning.id)
                    assertEquals("enc_1", reasoning.encrypted)
                    assertEquals(listOf("Checking"), reasoning.summary)
                    assertEquals(10, firstReply.metaInfo.inputTokensCount)
                    assertEquals(5, firstReply.metaInfo.outputTokensCount)
                    assertEquals(15, firstReply.metaInfo.totalTokensCount)

                    val firstReq = capturedBodies[0]
                    assertEquals("false", firstReq["store"]?.jsonPrimitive?.content)
                    assertEquals(
                        "high",
                        firstReq["reasoning"]
                            ?.jsonObject
                            ?.get("effort")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(512, firstReq["max_output_tokens"]?.jsonPrimitive?.int)
                    assertFalse("temperature" in firstReq)
                    assertFalse("top_p" in firstReq)
                    assertFalse("reasoning_effort" in firstReq)
                    assertEquals(listOf("reasoning.encrypted_content"), firstReq["include"]?.jsonArray?.map { it.jsonPrimitive.content })
                    assertEquals(
                        "function",
                        firstReq["tool_choice"]
                            ?.jsonObject
                            ?.get("type")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "echo",
                        firstReq["tool_choice"]
                            ?.jsonObject
                            ?.get("name")
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "developer",
                        firstReq
                            .getValue("input")
                            .jsonArray
                            .first()
                            .jsonObject["role"]
                            ?.jsonPrimitive
                            ?.content,
                    )

                    val toolResultImage =
                        AttachmentSource.Image(AttachmentContent.Binary.Bytes(byteArrayOf(4, 5, 6)), "jpeg", "image/jpeg")
                    val followUpPrompt =
                        firstPrompt.withMessages { initial ->
                            initial + firstReply +
                                Message.User(
                                    parts =
                                        listOf(
                                            MessagePart.Tool.Result(
                                                id = "call_1",
                                                tool = "echo",
                                                parts =
                                                    listOf(
                                                        MessagePart.Text("hi"),
                                                        MessagePart.Attachment(toolResultImage),
                                                    ),
                                            ),
                                        ),
                                    metaInfo = RequestMetaInfo.Empty,
                                )
                        }

                    sameScopeClient.execute(followUpPrompt, testModel, listOf(tool))
                    val sameScopeInput = capturedBodies[1].getValue("input").jsonArray.map { it.jsonObject }
                    val replayedReasoning = sameScopeInput.single { it["type"]?.jsonPrimitive?.content == "reasoning" }
                    assertEquals("rs_1", replayedReasoning["id"]?.jsonPrimitive?.content)
                    assertEquals("enc_1", replayedReasoning["encrypted_content"]?.jsonPrimitive?.content)
                    val progressItem =
                        sameScopeInput.single {
                            it["type"]?.jsonPrimitive?.content == "message" &&
                                it["role"]?.jsonPrimitive?.content == "assistant"
                        }
                    assertEquals("commentary", progressItem["phase"]?.jsonPrimitive?.content)
                    assertEquals(
                        "fc_1",
                        sameScopeInput.single { it["type"]?.jsonPrimitive?.content == "function_call" }["id"]?.jsonPrimitive?.content,
                    )
                    val toolOutput = sameScopeInput.single { it["type"]?.jsonPrimitive?.content == "function_call_output" }
                    assertEquals("call_1", toolOutput["call_id"]?.jsonPrimitive?.content)
                    val outputParts = toolOutput.getValue("output").jsonArray.map { it.jsonObject }
                    assertEquals("input_text", outputParts[0]["type"]?.jsonPrimitive?.content)
                    assertEquals(
                        "data:image/jpeg;base64,BAUG",
                        outputParts[1]["image_url"]?.jsonPrimitive?.content,
                    )

                    differentScopeClient.execute(followUpPrompt, testModel, listOf(tool))
                    val otherScopeInput = capturedBodies[2].getValue("input").jsonArray.map { it.jsonObject }
                    assertTrue(otherScopeInput.none { it["type"]?.jsonPrimitive?.content == "reasoning" })
                    assertTrue(otherScopeInput.none { "phase" in it })
                    assertNull(otherScopeInput.single { it["type"]?.jsonPrimitive?.content == "function_call" }["id"])
                } finally {
                    sameScopeClient.close()
                    differentScopeClient.close()
                }
            }
        }

    @Test
    fun responsesPreservesTemperatureWhenReasoningIsNoneAndReportsApiErrors() =
        runTest {
            lateinit var capturedBody: JsonObject
            var fail = false
            val engine =
                MockEngine { request ->
                    capturedBody = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    if (fail) {
                        respond(
                            """{"id":"resp_err","status":"failed","error":{"message":"Upstream exploded"}}""",
                            headers = jsonHeaders,
                        )
                    } else {
                        respond(
                            """{"id":"resp_ok","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}]}""",
                            headers = jsonHeaders,
                        )
                    }
                }
            HttpClient(engine).use { http ->
                val client =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = emptyList(),
                        baseUrl = "https://api.openai.com/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("s"),
                        preferredEndpoint = OpenAIEndpoint.Responses,
                        pinnedEndpoint = OpenAIEndpoint.Responses,
                        confirmEndpoint = {},
                    )
                try {
                    val prompt =
                        Prompt.build(
                            "none-reasoning",
                            params =
                                LLMParams(
                                    temperature = 0.4,
                                    additionalProperties =
                                        buildJsonObject {
                                            put("reasoning_effort", "none")
                                            put("top_p", 0.85)
                                            put("include", JsonArray(listOf(JsonPrimitive("message.output_text.logprobs"))))
                                        },
                                ),
                        ) {
                            user("hello")
                        }
                    assertEquals("ok", client.execute(prompt, testModel).textContent())
                    assertEquals(0.4, capturedBody["temperature"]?.jsonPrimitive?.content?.toDouble())
                    assertEquals(0.85, capturedBody["top_p"]?.jsonPrimitive?.content?.toDouble())
                    assertEquals(
                        listOf("message.output_text.logprobs"),
                        capturedBody["include"]?.jsonArray?.map { it.jsonPrimitive.content },
                    )
                    assertEquals(
                        "none",
                        capturedBody["reasoning"]
                            ?.jsonObject
                            ?.get("effort")
                            ?.jsonPrimitive
                            ?.content,
                    )

                    fail = true
                    val error = assertFailsWith<Exception> { client.execute(prompt, testModel) }
                    assertContains(error.message.orEmpty(), "Upstream exploded")
                    assertFailsWith<UnsupportedOperationException> { client.moderate(prompt, testModel) }
                } finally {
                    client.close()
                }
            }
        }

    @Test
    fun responsesFallbackSerializesReasoningWithoutReplayMetadata() =
        runTest {
            lateinit var capturedBody: JsonObject
            val engine =
                MockEngine { request ->
                    capturedBody = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    respond(
                        """{"id":"resp_ok","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"done"}]}]}""",
                        headers = jsonHeaders,
                    )
                }
            val scope = JsonPrimitive("same-scope")
            val assistantWithReasoning =
                Message.Assistant(
                    parts =
                        listOf(
                            MessagePart.Reasoning(
                                content = listOf("raw thought"),
                                summary = listOf("brief"),
                                encrypted = "opaque-bytes",
                                id = "rs_manual",
                            ),
                            MessagePart.Text("intermediate"),
                        ),
                    metaInfo =
                        ResponseMetaInfo.create(
                            ai.koog.utils.time.KoogClock.System,
                            metadata = buildJsonObject { put(AGENT_RESPONSES_SCOPE, scope) },
                        ),
                )
            HttpClient(engine).use { http ->
                val client =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = emptyList(),
                        baseUrl = "https://api.openai.com/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = scope,
                        preferredEndpoint = OpenAIEndpoint.Responses,
                        pinnedEndpoint = OpenAIEndpoint.Responses,
                        confirmEndpoint = {},
                    )
                try {
                    val prompt = Prompt.build("fallback") { message(assistantWithReasoning) }
                    assertEquals("done", client.execute(prompt, testModel).textContent())
                    val reasoningItem =
                        capturedBody
                            .getValue("input")
                            .jsonArray
                            .map { it.jsonObject }
                            .single { it["type"]?.jsonPrimitive?.content == "reasoning" }
                    assertEquals("rs_manual", reasoningItem["id"]?.jsonPrimitive?.content)
                    assertEquals("opaque-bytes", reasoningItem["encrypted_content"]?.jsonPrimitive?.content)
                    assertEquals(
                        "brief",
                        reasoningItem
                            .getValue("summary")
                            .jsonArray
                            .single()
                            .jsonObject["text"]
                            ?.jsonPrimitive
                            ?.content,
                    )
                    assertEquals(
                        "raw thought",
                        reasoningItem
                            .getValue("content")
                            .jsonArray
                            .single()
                            .jsonObject["text"]
                            ?.jsonPrimitive
                            ?.content,
                    )
                } finally {
                    client.close()
                }
            }
        }

    @Test
    fun autoFallbackSwitchesOn404And405AndRedactsCustomHeaders() =
        runTest {
            val secretHeader = "super-secret-header-value"
            val paths = mutableListOf<String>()
            val confirmed = mutableListOf<OpenAIEndpoint>()
            val engine =
                MockEngine { request ->
                    paths += request.url.encodedPath
                    when (paths.size) {
                        1 -> {
                            respond("Method Not Allowed", HttpStatusCode.MethodNotAllowed)
                        }

                        2 -> {
                            respond(
                                """{"id":"chat","choices":[{"message":{"role":"assistant","content":"ok"},"finish_reason":"stop"}]}""",
                                headers = jsonHeaders,
                            )
                        }

                        3 -> {
                            respond(
                                """{"error":{"code":"unsupported_endpoint","message":"Echoed $secretHeader"}}""",
                                HttpStatusCode.NotFound,
                            )
                        }

                        else -> {
                            respond(
                                """{"error":{"message":"Still failed with $secretHeader"}}""",
                                HttpStatusCode.BadGateway,
                            )
                        }
                    }
                }
            val tool = ToolDescriptor("ping", "Ping", emptyList())
            HttpClient(engine).use { http ->
                val client1 =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = listOf(AiRequestHeader("X-Secret", secretHeader)),
                        baseUrl = "https://gw.example/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("s1"),
                        preferredEndpoint = OpenAIEndpoint.Responses,
                        pinnedEndpoint = null,
                        confirmEndpoint = { confirmed += it },
                    )
                val client2 =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = listOf(AiRequestHeader("X-Secret", secretHeader)),
                        baseUrl = "https://gw.example/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("s2"),
                        preferredEndpoint = OpenAIEndpoint.Completions,
                        pinnedEndpoint = null,
                        confirmEndpoint = { confirmed += it },
                    )
                try {
                    assertEquals("ok", client1.execute(Prompt.build("a") { user("hi") }, testModel, listOf(tool)).textContent())
                    assertEquals<List<OpenAIEndpoint>>(listOf(OpenAIEndpoint.Completions), confirmed)

                    val failure =
                        assertFailsWith<KoogHttpClientException> {
                            client2.execute(Prompt.build("b") { user("hi") }, testModel, listOf(tool))
                        }
                    assertFalse(failure.errorBody.orEmpty().contains(secretHeader))
                    assertContains(failure.errorBody.orEmpty(), "[redacted]")
                    assertFalse(failure.stackTraceToString().contains(secretHeader))
                } finally {
                    client1.close()
                    client2.close()
                }
            }
            assertEquals(
                listOf("/v1/responses", "/v1/chat/completions", "/v1/chat/completions", "/v1/responses"),
                paths,
            )
        }

    @Test
    fun contextLengthMapPreservesKnownOpenAIModels() {
        val bridge = AiConfigKoogBridge()
        HttpClient(MockEngine { error("No HTTP request expected") }).use { http ->
            val factory = KtorKoogHttpClient.Factory(baseClient = http)
            for ((model, expected) in listOf(
                "gpt-4o" to 128_000L,
                "gpt-4.1" to 1_047_576L,
                "o3" to 200_000L,
                "gpt-5" to 400_000L,
                "gpt-5.4" to 1_050_000L,
                "gpt-5.6-sol" to 1_050_000L,
                "text-embedding-3-small" to 8_191L,
                "omni-moderation-latest" to 32_768L,
                "unknown-custom-model" to null,
            )) {
                val runtime =
                    assertNotNull(
                        bridge.createRuntime(
                            AppSettings.AiConfig(type = AppSettings.AiConfig.Type.OpenAI("https://api.openai.com/v1", "k", model)),
                            factory,
                        ),
                    )
                assertEquals(expected, runtime.model.contextLength, model)
                runtime.promptExecutor.close()
            }
        }
    }

    @Test
    fun chatCompletionsParsesReasoningFieldFallbackAndRejectsEmptyChoices() =
        runTest {
            var empty = false
            val engine =
                MockEngine {
                    if (empty) {
                        respond("""{"id":"chat","choices":[]}""", headers = jsonHeaders)
                    } else {
                        respond(
                            """{"id":"chat","choices":[{"message":{"role":"assistant","reasoning":"alt thought","content":null,"tool_calls":[{"id":"c1","type":"function","function":{"name":"t","arguments":"{}"}}]},"finish_reason":"tool_calls"}]}""",
                            headers = jsonHeaders,
                        )
                    }
                }
            HttpClient(engine).use { http ->
                val client =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = emptyList(),
                        baseUrl = "https://gw.example/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = JsonPrimitive("s"),
                        preferredEndpoint = OpenAIEndpoint.Completions,
                        pinnedEndpoint = OpenAIEndpoint.Completions,
                        confirmEndpoint = {},
                    )
                try {
                    val reply = client.execute(Prompt.build("r") { user("go") }, testModel)
                    assertEquals(
                        listOf("alt thought"),
                        reply.parts
                            .filterIsInstance<MessagePart.Reasoning>()
                            .single()
                            .content,
                    )
                    val echoedContent =
                        reply.rawResponse
                            ?.get("choices")
                            ?.jsonArray
                            ?.single()
                            ?.jsonObject
                            ?.get("message")
                            ?.jsonObject
                            ?.get("content")
                    assertEquals(JsonNull, echoedContent)
                    empty = true
                    assertFailsWith<Exception> { client.execute(Prompt.build("r2") { user("go") }, testModel) }
                } finally {
                    client.close()
                }
            }
        }

    @Test
    fun responsesReplaySkipsIdLessUnencryptedReasoningBeforeEncryptedReasoning() =
        runTest {
            lateinit var capturedBody: JsonObject
            val engine =
                MockEngine { request ->
                    capturedBody = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    respond(
                        """{"id":"resp_ok","status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"done"}]}]}""",
                        headers = jsonHeaders,
                    )
                }
            val scope = JsonPrimitive("scope-replay")
            val unencryptedItem =
                buildJsonObject {
                    put("type", "reasoning")
                    put("summary", JsonArray(listOf(buildJsonObject { put("text", "ephemeral") })))
                }
            val encryptedItem =
                buildJsonObject {
                    put("type", "reasoning")
                    put("id", "rs_enc")
                    put("encrypted_content", "opaque-enc")
                    put("summary", JsonArray(emptyList()))
                }
            val assistantMessage =
                Message.Assistant(
                    parts =
                        listOf(
                            MessagePart.Reasoning(
                                content = emptyList(),
                                summary = emptyList(),
                                encrypted = "opaque-enc",
                                id = "rs_enc",
                            ),
                            MessagePart.Text("intermediate"),
                        ),
                    metaInfo =
                        ResponseMetaInfo.create(
                            ai.koog.utils.time.KoogClock.System,
                            metadata =
                                buildJsonObject {
                                    put(AGENT_RESPONSES_SCOPE, scope)
                                    put(OPENAI_RESPONSES_REPLAY_ITEMS, JsonArray(listOf(unencryptedItem, encryptedItem)))
                                },
                        ),
                )
            HttpClient(engine).use { http ->
                val client =
                    AgentOpenAIClient(
                        apiKey = "k",
                        customHeaders = emptyList(),
                        baseUrl = "https://api.openai.com/v1/",
                        httpClientFactory = KtorKoogHttpClient.Factory(baseClient = http),
                        scope = scope,
                        preferredEndpoint = OpenAIEndpoint.Responses,
                        pinnedEndpoint = OpenAIEndpoint.Responses,
                        confirmEndpoint = {},
                    )
                try {
                    val prompt = Prompt.build("replay-filter") { message(assistantMessage) }
                    assertEquals("done", client.execute(prompt, testModel).textContent())
                    val reasoningItems =
                        capturedBody
                            .getValue("input")
                            .jsonArray
                            .map { it.jsonObject }
                            .filter { it["type"]?.jsonPrimitive?.content == "reasoning" }
                    val replayed = reasoningItems.single()
                    assertEquals("rs_enc", replayed["id"]?.jsonPrimitive?.content)
                    assertEquals("opaque-enc", replayed["encrypted_content"]?.jsonPrimitive?.content)
                } finally {
                    client.close()
                }
            }
        }

    private fun richSchemaTool(): ToolDescriptor =
        ToolDescriptor(
            name = "lookup",
            description = "Lookup data",
            requiredParameters = listOf(ToolParameterDescriptor("s", "Text", ToolParameterType.String)),
            optionalParameters =
                listOf(
                    ToolParameterDescriptor("i", "Int", ToolParameterType.Integer),
                    ToolParameterDescriptor("f", "Float", ToolParameterType.Float),
                    ToolParameterDescriptor("b", "Bool", ToolParameterType.Boolean),
                    ToolParameterDescriptor("n", "Null", ToolParameterType.Null),
                    ToolParameterDescriptor("e", "Enum", ToolParameterType.Enum(arrayOf("a", "b"))),
                    ToolParameterDescriptor("l", "List", ToolParameterType.List(ToolParameterType.String)),
                    ToolParameterDescriptor(
                        "o",
                        "Object",
                        ToolParameterType.Object(
                            properties = listOf(ToolParameterDescriptor("k", "Key", ToolParameterType.String)),
                            requiredProperties = listOf("k"),
                            additionalProperties = false,
                        ),
                    ),
                    ToolParameterDescriptor(
                        "u",
                        "Union",
                        ToolParameterType.AnyOf(
                            arrayOf(
                                ToolParameterDescriptor("", "", ToolParameterType.String),
                                ToolParameterDescriptor("", "", ToolParameterType.Null),
                            ),
                        ),
                    ),
                ),
        )
}
