package dev.dimension.flare.ui.presenter.settings

import dev.dimension.flare.data.datastore.model.AgentOpenAIApi
import dev.dimension.flare.data.datastore.model.AiRequestHeader
import dev.dimension.flare.data.datastore.model.AppSettings
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiConfigPresenterTest {
    private val basic = AppSettings.AiConfig.Type.OpenAI("https://basic.example/", "key", "light", "low", "{\"seed\":1}")

    @Test
    fun independentAgentStartsFromBasicAndEditsStayIsolated() {
        val shared = AppSettings.AiConfig(type = basic)
        val independent = shared.withAgentConfigInheritance(false)
        assertEquals(basic, independent.agentType)

        val edited = independent.updateOpenAIConfig(agentConfig = true) { copy(model = "strong", reasoningEffort = "high") }
        assertEquals(basic, edited.type)
        assertEquals(basic.copy(model = "strong", reasoningEffort = "high"), edited.agentType)
        val changedBasic = edited.updateOpenAIConfig(agentConfig = false) { copy(apiKey = "new-basic-key") }
        assertEquals(edited.agentType, changedBasic.agentType)
        assertEquals(basic.copy(apiKey = "new-basic-key"), changedBasic.type)
    }

    @Test
    fun returningToSharedSettingsFollowsLaterBasicEdits() {
        val independent = AppSettings.AiConfig(type = basic, agentType = basic.copy(model = "strong"))
        val shared = independent.withAgentConfigInheritance(true).updateOpenAIConfig(agentConfig = false) { copy(model = "new-light") }
        assertNull(shared.agentType)
        assertEquals(basic.copy(model = "new-light"), shared.effectiveAgentType)
    }

    @Test
    fun agentProtocolDefaultsToAutoAndPersistsWithSharedCredentials() {
        val legacy = Json.decodeFromString<AppSettings.AiConfig>("{}")
        assertEquals(AgentOpenAIApi.Auto, legacy.agentOpenAIApi)
        val settings = legacy.copy(type = basic, agentOpenAIApi = AgentOpenAIApi.Responses)
        val restored = Json.decodeFromString<AppSettings.AiConfig>(Json.encodeToString(settings))
        val sharedAgain = restored.withAgentConfigInheritance(false).withAgentConfigInheritance(true)
        assertEquals(AgentOpenAIApi.Responses, sharedAgain.agentOpenAIApi)
        assertNull(sharedAgain.agentType)
        assertEquals(basic, sharedAgain.effectiveAgentType)
    }

    @Test
    fun onDeviceBasicCanCreateAnIndependentRemoteAgent() {
        val independent = AppSettings.AiConfig(type = AppSettings.AiConfig.Type.OnDevice).withAgentConfigInheritance(false)
        assertEquals(AppSettings.AiConfig.Type.OnDevice, independent.type)
        assertEquals(AppSettings.AiConfig.Type.OpenAI("", "", ""), independent.agentType)
        assertEquals(independent, independent.withAgentConfigInheritance(false))
    }

    @Test
    fun normalizeExcludedLanguages_trimsSplitsAndDeduplicatesByCanonicalLanguage() {
        assertEquals(
            listOf("en-US", "zh-CN", "ja"),
            normalizeExcludedLanguages(
                listOf(
                    " en-US ",
                    "en-GB",
                    "zh-CN, zh-Hans",
                    "\nja\n",
                ),
            ),
        )
    }

    @Test
    fun formatOpenAIModelLoadError_redactsApiKeyAndCustomHeaders() {
        val error =
            IllegalStateException(
                "HTTP 401: invalid key \"sk-secret-key\" for token \"header\\\"secret\"",
            )
        val formatted =
            formatOpenAIModelLoadError(
                throwable = error,
                apiKey = "sk-secret-key",
                customHeaders = listOf(AiRequestHeader("X-Token", "header\"secret")),
            )

        assertFalse(formatted.contains("sk-secret-key"))
        assertFalse(formatted.contains("header\"secret"))
        assertTrue(formatted.contains("[redacted]"))
    }

    @Test
    fun formatOpenAIModelLoadError_preservesLoopbackWithShortPlaceholderApiKey() {
        val cleartextError =
            IllegalStateException(
                "CLEARTEXT communication to 127.0.0.1 not permitted by network security policy",
            )
        assertEquals(
            "CLEARTEXT communication to 127.0.0.1 not permitted by network security policy",
            formatOpenAIModelLoadError(cleartextError, apiKey = "1", customHeaders = emptyList()),
        )

        val bearerError = IllegalStateException("Unauthorized: Bearer 1")
        assertEquals(
            "Unauthorized: [redacted]",
            formatOpenAIModelLoadError(bearerError, apiKey = "1", customHeaders = emptyList()),
        )
    }

    @Test
    fun formatOpenAIModelLoadError_normalizesWhitespaceTruncatesAndFallsBackToTypeName() {
        val longMessage = "line 1\n\t" + "x".repeat(300)
        val truncated = formatOpenAIModelLoadError(IllegalStateException(longMessage), "", emptyList())
        assertTrue(truncated.startsWith("line 1 "))
        assertFalse(truncated.contains('\n'))
        assertTrue(truncated.endsWith("…"))
        assertEquals(240, truncated.length)

        val fallback = formatOpenAIModelLoadError(IllegalStateException(), "", emptyList())
        assertEquals("IllegalStateException", fallback)
    }
}
