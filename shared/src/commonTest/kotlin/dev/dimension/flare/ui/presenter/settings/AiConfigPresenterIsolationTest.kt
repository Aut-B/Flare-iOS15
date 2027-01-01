package dev.dimension.flare.ui.presenter.settings

import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AgentOpenAIApi
import dev.dimension.flare.data.datastore.model.AiRequestHeader
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.ui.model.UiState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AiConfigPresenterIsolationTest : RobolectricTest() {
    @Test
    fun twoPresentersInOneCompositionKeepIndependentState() = checkIsolation(sharedComposition = true)

    @Test
    fun twoPresenterCompositionsKeepIndependentState() = checkIsolation(sharedComposition = false)

    @Test
    fun modelLoadErrorRedactsSecretsAndReloadRecovers() =
        withAiConfigPresenterTest(
            handler = { attempts, _ ->
                if (attempts == 1) {
                    respond(
                        """{"error":{"message":"Rejected sk-live-secret-999 and tenant-secret-456"}}""",
                        HttpStatusCode.Unauthorized,
                    )
                } else {
                    respond("""{"data":[{"id":"local-model"}]}""")
                }
            },
        ) { dataStore, scope, attemptCount ->
            val apiKey = "sk-live-secret-999"
            val headerSecret = "tenant-secret-456"
            val config =
                AppSettings.AiConfig.Type.OpenAI(
                    serverUrl = "http://127.0.0.1:7863/v1/",
                    apiKey = apiKey,
                    customHeaders = listOf(AiRequestHeader("X-Tenant", headerSecret)),
                )
            dataStore.appSettingsStore.updateData { it.copy(aiConfig = AppSettings.AiConfig(type = config)) }
            val presenter = AiConfigPresenter()
            val states = moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.stateIn(scope)
            val failed = states.first { it.openAIModels is UiState.Error }
            val error = (failed.openAIModels as UiState.Error).throwable
            val message = error.message.orEmpty()
            assertTrue(message.contains("401"))
            assertTrue(message.contains("Rejected"))
            assertFalse(message.contains(apiKey))
            assertFalse(message.contains(headerSecret))
            assertFalse(error.stackTraceToString().contains(apiKey))
            assertFalse(error.stackTraceToString().contains(headerSecret))

            failed.reloadOpenAIModels()
            val recovered = states.first { (it.openAIModels as? UiState.Success)?.data == listOf("local-model") }
            assertEquals(listOf("local-model"), (recovered.openAIModels as UiState.Success).data)
            assertEquals(2, attemptCount())
        }

    @Test
    fun reloadAfterServerEditUsesLatestConfigImmediately() =
        withAiConfigPresenterTest(
            handler = { _, request ->
                if (request.url.host == "broken.example") {
                    respond("""{"error":{"message":"Unavailable"}}""", HttpStatusCode.BadGateway)
                } else {
                    respond("""{"data":[{"id":"${request.url.host}-model"}]}""")
                }
            },
        ) { dataStore, scope, attemptCount ->
            dataStore.appSettingsStore.updateData {
                it.copy(aiConfig = AppSettings.AiConfig(type = AppSettings.AiConfig.Type.OpenAI("https://broken.example/v1/", "")))
            }
            val presenter = AiConfigPresenter()
            val states = moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.stateIn(scope)
            val failed = states.first { it.openAIModels is UiState.Error }
            assertEquals(1, attemptCount())

            failed.setOpenAIServerUrl("https://fixed.example/v1/")
            val updated = states.first { it.openAIServerUrl == "https://fixed.example/v1/" }
            updated.reloadOpenAIModels()
            val recovered = states.first { (it.openAIModels as? UiState.Success)?.data == listOf("fixed.example-model") }
            assertEquals(listOf("fixed.example-model"), (recovered.openAIModels as UiState.Success).data)
            assertEquals(2, attemptCount())
        }

    @Test
    fun cancellingInFlightModelFetchDoesNotEmitCancellationError() {
        val firstStarted = CompletableDeferred<Unit>()
        val neverFinishes = CompletableDeferred<Unit>()
        val seenErrors = mutableListOf<UiState.Error<*>>()
        withAiConfigPresenterTest(
            handler = { _, request ->
                if (request.url.host == "slow.example") {
                    firstStarted.complete(Unit)
                    neverFinishes.await()
                }
                respond("""{"data":[{"id":"fast-model"}]}""")
            },
        ) { dataStore, scope, _ ->
            dataStore.appSettingsStore.updateData {
                it.copy(aiConfig = AppSettings.AiConfig(type = AppSettings.AiConfig.Type.OpenAI("https://slow.example/v1/", "")))
            }
            val presenter = AiConfigPresenter()
            val states =
                moleculeFlow(RecompositionMode.Immediate) {
                    presenter.body().also { state ->
                        (state.openAIModels as? UiState.Error)?.let(seenErrors::add)
                    }
                }.stateIn(scope)
            firstStarted.await()
            states.value.setOpenAIServerUrl("https://fast.example/v1/")
            val loaded = states.first { (it.openAIModels as? UiState.Success)?.data == listOf("fast-model") }
            assertEquals(listOf("fast-model"), (loaded.openAIModels as UiState.Success).data)
            assertTrue(seenErrors.isEmpty())
        }
    }

    private fun withAiConfigPresenterTest(
        handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(
            attempt: Int,
            request: io.ktor.client.request.HttpRequestData,
        ) -> io.ktor.client.request.HttpResponseData,
        block: suspend (
            dataStore: AppDataStore,
            scope: CoroutineScope,
            attemptCount: () -> Int,
        ) -> Unit,
    ) = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val root = createTestRootPath()
        val dataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
        val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
        var attempts = 0
        val service =
            OpenAIService { clientConfig ->
                HttpClient(
                    MockEngine { request ->
                        attempts++
                        handler(attempts, request)
                    },
                    clientConfig,
                )
            }
        startKoin {
            modules(
                module {
                    testSingle { dataStore }
                    testSingle { service }
                    testSingle<OnDeviceAI> { unusedOnDeviceAI() }
                },
            )
        }
        try {
            block(dataStore, scope) { attempts }
        } finally {
            scope.cancel()
            stopKoin()
            Dispatchers.resetMain()
            deleteTestRootPath(root)
        }
    }

    private fun unusedOnDeviceAI(): OnDeviceAI =
        object : OnDeviceAI {
            override suspend fun isAvailable() = true

            override suspend fun translate(
                source: String,
                targetLanguage: String,
                prompt: String,
            ): String? = error("Unused")

            override suspend fun tldr(
                source: String,
                targetLanguage: String,
                prompt: String,
            ): String? = error("Unused")
        }

    private fun checkIsolation(sharedComposition: Boolean) =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val root = createTestRootPath()
            val dataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            var scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            val basic = AppSettings.AiConfig.Type.OpenAI("https://basic.example/", "basic-key", "light", "low", "{\"seed\":1}")
            val agent = AppSettings.AiConfig.Type.OpenAI("https://agent.example/", "agent-key", "strong", "high", "{\"seed\":2}")
            val service =
                OpenAIService {
                    HttpClient(
                        MockEngine { request ->
                            respond("""{"data":[{"id":"${request.url.host}:${request.headers[HttpHeaders.Authorization]}"}]}""")
                        },
                    )
                }
            startKoin {
                modules(
                    module {
                        testSingle { dataStore }
                        testSingle { service }
                        testSingle<OnDeviceAI> {
                            object : OnDeviceAI {
                                override suspend fun isAvailable() = true

                                override suspend fun translate(
                                    source: String,
                                    targetLanguage: String,
                                    prompt: String,
                                ): String? = error("Unused")

                                override suspend fun tldr(
                                    source: String,
                                    targetLanguage: String,
                                    prompt: String,
                                ): String? = error("Unused")
                            }
                        }
                    },
                )
            }
            try {
                dataStore.appSettingsStore.updateData { it.copy(aiConfig = AppSettings.AiConfig(type = basic, agentType = agent)) }
                var states = presenterStates(scope, sharedComposition)
                val initial = states.first { (base, override) -> base.hasConfig(basic) && override.hasConfig(agent) }
                assertFalse(initial.first.isAgentConfig)
                assertTrue(initial.second.isAgentConfig)
                assertFalse(initial.second.useSharedConfig)
                val loaded = states.first { (base, override) -> base.hasModels(basic) && override.hasModels(agent) }
                assertEquals(listOf(AiTypeOption.OnDevice, AiTypeOption.OpenAI), loaded.first.supportedTypes)
                assertEquals(listOf(AiTypeOption.OpenAI), loaded.second.supportedTypes)
                val reasoningEfforts = listOf("", "none", "minimal", "low", "medium", "high", "xhigh", "max")
                assertEquals(reasoningEfforts, loaded.first.supportedOpenAIReasoningEfforts.map { it.value })
                assertEquals(reasoningEfforts, loaded.second.supportedOpenAIReasoningEfforts.map { it.value })

                // Dialog callbacks may outlive their snapshot; interleaved saves must use the latest stored config.
                val updatedBasic =
                    basic.copy(
                        serverUrl = "https://new-basic.example/",
                        apiKey = "new-basic-key",
                        model = "new-light",
                        reasoningEffort = "xhigh",
                        extraBody = "{\"seed\":3}",
                        contextWindow = 32768,
                    )
                val updatedAgent =
                    agent.copy(
                        serverUrl = "https://new-agent.example/",
                        apiKey = "new-agent-key",
                        model = "new-strong",
                        reasoningEffort = "max",
                        extraBody = "{\"seed\":4}",
                        contextWindow = 131072,
                    )
                initial.first.setOpenAIServerUrl(updatedBasic.serverUrl)
                initial.second.setOpenAIServerUrl(updatedAgent.serverUrl)
                initial.second.setOpenAIApiKey(updatedAgent.apiKey)
                initial.first.setOpenAIApiKey(updatedBasic.apiKey)
                initial.first.setOpenAIModel(updatedBasic.model)
                initial.second.setOpenAIModel(updatedAgent.model)
                initial.second.setOpenAIReasoningEffort(AiReasoningEffortOption.Max)
                initial.first.setOpenAIReasoningEffort(AiReasoningEffortOption.XHigh)
                assertTrue(initial.first.isValidOpenAIContextWindow(""))
                assertTrue(initial.first.isValidOpenAIContextWindow(" 32768 "))
                assertFalse(initial.first.isValidOpenAIContextWindow("512"))
                assertFalse(initial.first.isValidOpenAIContextWindow("invalid"))
                initial.first.setOpenAIContextWindow("32768")
                initial.second.setOpenAIContextWindow("131072")
                initial.first.setOpenAIExtraBody(updatedBasic.extraBody)
                initial.second.setOpenAIExtraBody(updatedAgent.extraBody)
                states.first { (base, override) -> base.hasConfig(updatedBasic) && override.hasConfig(updatedAgent) }
                states.first { (base, override) -> base.hasModels(updatedBasic) && override.hasModels(updatedAgent) }
                assertEquals(
                    AppSettings.AiConfig(type = updatedBasic, agentType = updatedAgent),
                    dataStore.appSettingsStore.data
                        .first()
                        .aiConfig,
                )

                scope.cancel()
                scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
                states = presenterStates(scope, sharedComposition)
                val restored = states.first { (base, override) -> base.hasConfig(updatedBasic) && override.hasConfig(updatedAgent) }
                restored.second.setUseSharedConfig(true)
                val inherited = states.first { (_, override) -> override.useSharedConfig && override.hasConfig(updatedBasic) }
                assertNull(
                    dataStore.appSettingsStore.data
                        .first()
                        .aiConfig.agentType,
                )
                inherited.second.setAgentOpenAIApi(AgentOpenAIApi.Responses)
                val configured = states.first { (_, agent) -> agent.agentOpenAIApi == AgentOpenAIApi.Responses }
                assertTrue(configured.second.useSharedConfig)
                assertTrue(configured.first.hasConfig(updatedBasic))
                inherited.first.setOpenAIModel("inherited-model")
                val changedBasic = updatedBasic.copy(model = "inherited-model")
                val following = states.first { (base, override) -> base.hasConfig(changedBasic) && override.hasConfig(changedBasic) }
                following.second.setUseSharedConfig(false)
                val independent = states.first { (_, override) -> !override.useSharedConfig && override.hasConfig(changedBasic) }
                independent.second.setOpenAIModel("independent-again")
                states.first { (base, override) ->
                    base.hasConfig(changedBasic) &&
                        override.hasConfig(changedBasic.copy(model = "independent-again"))
                }
                assertEquals(
                    changedBasic,
                    dataStore.appSettingsStore.data
                        .first()
                        .aiConfig.type,
                )
                for ((basicEffort, agentEffort) in loaded.first.supportedOpenAIReasoningEfforts.zip(
                    loaded.second.supportedOpenAIReasoningEfforts.reversed(),
                )) {
                    independent.first.setOpenAIReasoningEffort(basicEffort)
                    independent.second.setOpenAIReasoningEffort(agentEffort)
                    val expectedBasic = changedBasic.copy(reasoningEffort = basicEffort.value)
                    val expectedAgent = changedBasic.copy(model = "independent-again", reasoningEffort = agentEffort.value)
                    states.first { (base, override) -> base.hasConfig(expectedBasic) && override.hasConfig(expectedAgent) }
                    assertEquals(
                        AppSettings.AiConfig(
                            type = expectedBasic,
                            agentType = expectedAgent,
                            agentOpenAIApi = AgentOpenAIApi.Responses,
                        ),
                        dataStore.appSettingsStore.data
                            .first()
                            .aiConfig,
                    )
                }
            } finally {
                scope.cancel()
                stopKoin()
                Dispatchers.resetMain()
                deleteTestRootPath(root)
            }
        }

    private suspend fun presenterStates(
        scope: CoroutineScope,
        sharedComposition: Boolean,
    ) = if (sharedComposition) {
        val basic = AiConfigPresenter()
        val agent = AiConfigPresenter(agentConfig = true)
        moleculeFlow(RecompositionMode.Immediate) { basic.body() to agent.body() }
    } else {
        val basic = AiConfigPresenter()
        val agent = AiConfigPresenter(agentConfig = true)
        combine(
            moleculeFlow(RecompositionMode.Immediate) { basic.body() },
            moleculeFlow(RecompositionMode.Immediate) { agent.body() },
        ) { base, override -> base to override }
    }.stateIn(scope)

    private fun AiConfigPresenter.State.hasConfig(config: AppSettings.AiConfig.Type.OpenAI) =
        openAIServerUrl == config.serverUrl && openAIApiKey == config.apiKey && openAIModel == config.model &&
            openAIReasoningEffort.value == config.reasoningEffort && openAIExtraBody == config.extraBody &&
            openAIContextWindow == config.contextWindow?.toString().orEmpty()

    private fun AiConfigPresenter.State.hasModels(config: AppSettings.AiConfig.Type.OpenAI) =
        (openAIModels as? UiState.Success)?.data ==
            listOf("${config.serverUrl.removePrefix("https://").removeSuffix("/")}:Bearer ${config.apiKey}")
}
