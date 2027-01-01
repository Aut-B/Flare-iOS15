package dev.dimension.flare.data.datasource.xqt

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsDataSource
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.xqt.XQT_JSON
import dev.dimension.flare.data.network.xqt.api.createUserApi
import dev.dimension.flare.data.network.xqt.api.createV11PostApi
import dev.dimension.flare.data.platform.XQTCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class XQTAccountProfileEditorTest {
    private val accountKey = MicroBlogKey("44196397", "x.com")

    @Test
    fun loadDraftExtractsExpandedUrlAndAppliesXLimitsAndFlags() =
        runTest {
            val client =
                newClient(
                    MockEngine { request ->
                        assertEquals(HttpMethod.Get, request.method)
                        assertTrue(request.url.encodedPath.endsWith("/UserByRestId"))
                        respondJson(
                            userResult(
                                """
                                {
                                  "__typename": "User",
                                  "rest_id": "44196397",
                                  "legacy": {
                                    "name": "Alice",
                                    "screen_name": "alice",
                                    "description": "Hello Flare",
                                    "location": "Tokyo",
                                    "url": "https://t.co/short123",
                                    "protected": true,
                                    "profile_image_url_https": "https://pbs.twimg.com/profile_images/1/avatar_normal.jpg",
                                    "profile_banner_url": "https://pbs.twimg.com/profile_banners/1/123",
                                    "entities": {
                                      "url": {
                                        "urls": [
                                          {
                                            "url": "https://t.co/short123",
                                            "expanded_url": "https://flare.app",
                                            "display_url": "flare.app",
                                            "indices": [0, 23]
                                          }
                                        ]
                                      }
                                    }
                                  }
                                }
                                """.trimIndent(),
                            ),
                        )
                    },
                )
            try {
                val draft = createEditor(client).loadDraft()

                val displayName = assertNotNull(draft.displayName)
                assertEquals("Alice", displayName.value)
                assertEquals(50, displayName.maxLength)
                assertFalse(displayName.allowBlank)
                assertEquals(TextLengthMode.CodePoints, displayName.lengthMode)

                val bio = assertNotNull(draft.bio)
                assertEquals("Hello Flare", bio.value)
                assertEquals(160, bio.maxLength)
                assertTrue(bio.allowBlank)
                assertEquals(TextLengthMode.CodePoints, bio.lengthMode)

                val avatar = assertNotNull(draft.avatar)
                assertTrue(avatar.supportsUpload)
                assertFalse(avatar.supportsUrlInput)
                assertFalse(avatar.canRemove)
                assertEquals(2L * 1024 * 1024, avatar.maxSizeBytes)
                assertEquals(XQT_AVATAR_COMPRESSION, avatar.compression)
                assertEquals(XQT_SUPPORTED_IMAGE_INPUT_MIME_TYPES, avatar.supportedMimeTypes)
                assertEquals("https://pbs.twimg.com/profile_images/1/avatar.jpg", avatar.currentUrl)

                val banner = assertNotNull(draft.banner)
                assertTrue(banner.supportsUpload)
                assertFalse(banner.supportsUrlInput)
                assertTrue(banner.canRemove)
                assertEquals(5L * 1024 * 1024, banner.maxSizeBytes)
                assertEquals(XQT_BANNER_COMPRESSION, banner.compression)
                assertEquals(XQT_SUPPORTED_IMAGE_INPUT_MIME_TYPES, banner.supportedMimeTypes)
                assertEquals("https://pbs.twimg.com/profile_banners/1/123", banner.currentUrl)

                val profileInfoSection = draft.sections.first { it.id == "profile_info" }
                assertEquals(UiStrings.AccountEditSectionProfileInfo.asText(), profileInfoSection.title)

                val locationField =
                    assertIs<AccountEditField.Text>(profileInfoSection.fields.first { it.id == "location" })
                assertEquals(UiStrings.AccountEditFieldLocation.asText(), locationField.label)
                assertEquals("Tokyo", locationField.value)
                assertEquals(30, locationField.maxLength)
                assertTrue(locationField.singleLine)
                assertEquals(AccountEditField.Text.InputKind.Plain, locationField.inputKind)

                val urlField =
                    assertIs<AccountEditField.Text>(profileInfoSection.fields.first { it.id == "url" })
                assertEquals(UiStrings.AccountEditFieldWebsite.asText(), urlField.label)
                assertEquals("https://flare.app", urlField.value)
                assertFalse(urlField.value.contains("t.co"))
                assertEquals(100, urlField.maxLength)
                assertTrue(urlField.singleLine)
                assertEquals(AccountEditField.Text.InputKind.Url, urlField.inputKind)

                val privacySection = draft.sections.first { it.id == "privacy" }
                assertEquals(UiStrings.AccountEditSectionPrivacy.asText(), privacySection.title)

                val protectedField =
                    assertIs<AccountEditField.Toggle>(privacySection.fields.first { it.id == "protected" })
                assertEquals(UiStrings.AccountEditFieldProtected.asText(), protectedField.label)
                assertTrue(protectedField.value)
            } finally {
                client.close()
            }
        }

    @Test
    fun loadDraftFallsBackToCoreNamePrivacyLocationProfileBioAvatarAndRawUrl() =
        runTest {
            val client =
                newClient(
                    MockEngine {
                        respondJson(
                            userResult(
                                """
                                {
                                  "__typename": "User",
                                  "rest_id": "44196397",
                                  "core": { "name": "Core Alice", "screen_name": "alice" },
                                  "privacy": { "protected": true },
                                  "location": { "location": "Osaka" },
                                  "profile_bio": { "description": "Top-level bio" },
                                  "avatar": { "image_url": "https://pbs.twimg.com/profile_images/2/pic_normal.png" },
                                  "legacy": {
                                    "url": "https://fallback.example"
                                  }
                                }
                                """.trimIndent(),
                            ),
                        )
                    },
                )
            try {
                val draft = createEditor(client).loadDraft()
                assertEquals("Core Alice", draft.displayName?.value)
                assertEquals("Top-level bio", draft.bio?.value)
                assertEquals("https://pbs.twimg.com/profile_images/2/pic.png", draft.avatar?.currentUrl)
                assertNull(draft.banner?.currentUrl)
                assertEquals("Osaka", draft.textField("location")?.value)
                assertEquals("https://fallback.example", draft.textField("url")?.value)
                assertTrue(draft.toggleField("protected")?.value == true)
            } finally {
                client.close()
            }
        }

    @Test
    fun loadDraftFailsOnHttpErrorGraphQlErrorsAndUnavailableUser() =
        runTest {
            var status = HttpStatusCode.TooManyRequests
            var body = "{}"
            val client =
                newClient(
                    MockEngine {
                        respondJson(body, status)
                    },
                )
            try {
                val editor = createEditor(client)
                val rateLimit = assertFailsWith<IllegalStateException> { editor.loadDraft() }
                assertContains(rateLimit.message.orEmpty(), "429")

                status = HttpStatusCode.OK
                body = """{"data":{"user":{}},"errors":[{"message":"Rate limited"}]}"""
                val graphqlError = assertFailsWith<IllegalStateException> { editor.loadDraft() }
                assertContains(graphqlError.message.orEmpty(), "Rate limited")

                body = userResult("""{"__typename":"UserUnavailable","reason":"Suspended"}""")
                assertFailsWith<IllegalStateException> { editor.loadDraft() }
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileChangingOnlyBioCallsOnlyUpdateProfileEndpoint() =
        runTest {
            val requests = mutableListOf<Pair<String, Parameters>>()
            var refreshCount = 0
            val client =
                newClient(
                    MockEngine { request ->
                        assertEquals(HttpMethod.Post, request.method)
                        requests += request.url.encodedPath to request.formParams()
                        when (request.url.encodedPath) {
                            "/1.1/account/update_profile.json" -> respondJson("""{"id_str":"44196397"}""")
                            else -> error("Unexpected endpoint: ${request.url.encodedPath}")
                        }
                    },
                )
            try {
                val editor =
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshCount += 1 },
                    )
                val draft = loadDraftFrom(baselineUserJson())
                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice",
                            bio = "Updated bio",
                            fieldValues =
                                mapOf(
                                    "location" to AccountEditFieldValue.Text("Tokyo"),
                                    "url" to AccountEditFieldValue.Text("https://flare.app"),
                                    "protected" to AccountEditFieldValue.Toggle(false),
                                ),
                        ),
                )

                assertEquals(1, requests.size)
                val (path, params) = requests.single()
                assertEquals("/1.1/account/update_profile.json", path)
                assertEquals("Updated bio", params["description"])
                assertEquals("true", params["skip_status"])
                assertNull(params["name"])
                assertNull(params["location"])
                assertNull(params["url"])
                assertEquals(1, refreshCount)
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileWithNoChangesMakesNoRequestsAndDoesNotRefresh() =
        runTest {
            var refreshCount = 0
            val client =
                newClient(
                    MockEngine { request ->
                        error("Unexpected request: ${request.method.value} ${request.url.encodedPath}")
                    },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                createEditor(
                    client = client,
                    onProfileUpdated = { refreshCount += 1 },
                ).saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice",
                            bio = "Initial bio",
                            fieldValues =
                                mapOf(
                                    "location" to AccountEditFieldValue.Text("Tokyo"),
                                    "url" to AccountEditFieldValue.Text("https://flare.app"),
                                    "protected" to AccountEditFieldValue.Toggle(false),
                                ),
                        ),
                )
                assertEquals(0, refreshCount)
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileClearingOptionalTextFieldsSendsEmptyStrings() =
        runTest {
            val requests = mutableListOf<Pair<String, Parameters>>()
            var refreshCount = 0
            val client =
                newClient(
                    MockEngine { request ->
                        requests += request.url.encodedPath to request.formParams()
                        respondJson("""{"id_str":"44196397"}""")
                    },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                createEditor(
                    client = client,
                    onProfileUpdated = { refreshCount += 1 },
                ).saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            bio = "",
                            fieldValues =
                                mapOf(
                                    "location" to AccountEditFieldValue.Text(""),
                                    "url" to AccountEditFieldValue.Text(""),
                                ),
                        ),
                )

                assertEquals(1, requests.size)
                val (path, params) = requests.single()
                assertEquals("/1.1/account/update_profile.json", path)
                assertEquals("", params["description"])
                assertEquals("", params["location"])
                assertEquals("", params["url"])
                assertEquals("true", params["skip_status"])
                assertNull(params["name"])
                assertEquals(1, refreshCount)
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileRemovingBannerAndTogglingProtectedCallsChangedEndpointsInSequence() =
        runTest {
            val events = mutableListOf<String>()
            var settingsParams: Parameters? = null
            val client =
                newClient(
                    MockEngine { request ->
                        events += request.url.encodedPath
                        when (request.url.encodedPath) {
                            "/1.1/account/remove_profile_banner.json" -> {
                                respond("", HttpStatusCode.OK)
                            }

                            "/1.1/account/settings.json" -> {
                                settingsParams = request.formParams()
                                respondJson("""{"protected":true}""")
                            }

                            else -> {
                                error("Unexpected endpoint: ${request.url.encodedPath}")
                            }
                        }
                    },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                createEditor(
                    client = client,
                    onProfileUpdated = { events += "refresh" },
                ).saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            banner = ProfileImageChange.Remove,
                            fieldValues = mapOf("protected" to AccountEditFieldValue.Toggle(true)),
                        ),
                )

                assertEquals(
                    listOf(
                        "/1.1/account/remove_profile_banner.json",
                        "/1.1/account/settings.json",
                        "refresh",
                    ),
                    events,
                )
                assertEquals("true", settingsParams?.get("protected"))
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileMultiSaveUsesUpdatedDraftBaseline() =
        runTest {
            val requests = mutableListOf<Pair<String, Parameters>>()
            var refreshCount = 0
            val client =
                newClient(
                    MockEngine { request ->
                        requests += request.url.encodedPath to request.formParams()
                        when (request.url.encodedPath) {
                            "/1.1/account/update_profile.json" -> respondJson("""{"id_str":"44196397"}""")
                            "/1.1/account/settings.json" -> respondJson("""{"protected":true}""")
                            else -> error("Unexpected endpoint: ${request.url.encodedPath}")
                        }
                    },
                )
            try {
                val editor =
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshCount += 1 },
                    )
                val initialDraft = loadDraftFrom(baselineUserJson())
                editor.saveProfile(
                    draft = initialDraft,
                    submission =
                        AccountProfileSubmission(
                            bio = "Second bio",
                            fieldValues = mapOf("protected" to AccountEditFieldValue.Toggle(true)),
                        ),
                )
                requests.clear()

                // Mimic AccountEditFormSession.afterSave keeping opaqueState untouched while updating draft fields.
                val updatedDraft =
                    initialDraft.copy(
                        bio = initialDraft.bio?.copy(value = "Second bio"),
                        sections =
                            initialDraft.sections
                                .map { section ->
                                    section.copy(
                                        fields =
                                            section.fields
                                                .map { field ->
                                                    if (field is AccountEditField.Toggle && field.id == "protected") {
                                                        field.copy(value = true)
                                                    } else {
                                                        field
                                                    }
                                                }.toImmutableList(),
                                    )
                                }.toImmutableList(),
                    )
                editor.saveProfile(
                    draft = updatedDraft,
                    submission =
                        AccountProfileSubmission(
                            bio = "Second bio",
                            fieldValues =
                                mapOf(
                                    "location" to AccountEditFieldValue.Text("Kyoto"),
                                    "protected" to AccountEditFieldValue.Toggle(true),
                                ),
                        ),
                )

                assertEquals(1, requests.size)
                val (path, params) = requests.single()
                assertEquals("/1.1/account/update_profile.json", path)
                assertEquals("Kyoto", params["location"])
                assertNull(params["description"])
                assertNull(params["name"])
                assertNull(params["url"])
                assertEquals(2, refreshCount)
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfilePartialFailureRefreshesCacheOnceAndThrowsStepError() =
        runTest {
            val events = mutableListOf<String>()
            val client =
                newClient(
                    MockEngine { request ->
                        events += request.url.encodedPath
                        when (request.url.encodedPath) {
                            "/1.1/account/update_profile.json" -> {
                                respondJson("""{"id_str":"44196397"}""")
                            }

                            "/1.1/account/remove_profile_banner.json" -> {
                                respondJson(
                                    """{"errors":[{"code":131,"message":"Internal error"}]}""",
                                    HttpStatusCode.InternalServerError,
                                )
                            }

                            else -> {
                                error("Step 3 must not run after step 2 failure: ${request.url.encodedPath}")
                            }
                        }
                    },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                val error =
                    assertFailsWith<IllegalStateException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { events += "refresh" },
                        ).saveProfile(
                            draft = draft,
                            submission =
                                AccountProfileSubmission(
                                    bio = "Updated bio",
                                    banner = ProfileImageChange.Remove,
                                    fieldValues = mapOf("protected" to AccountEditFieldValue.Toggle(true)),
                                ),
                        )
                    }

                assertContains(error.message.orEmpty(), "500")
                assertContains(error.message.orEmpty(), "Internal error")
                assertEquals(
                    listOf(
                        "/1.1/account/update_profile.json",
                        "/1.1/account/remove_profile_banner.json",
                        "refresh",
                    ),
                    events,
                )
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfilePartialFailureDoesNotMaskStepErrorWhenRefreshAlsoFails() =
        runTest {
            val refreshError = IOException("offline during refresh")
            val client =
                newClient(
                    MockEngine { request ->
                        when (request.url.encodedPath) {
                            "/1.1/account/update_profile.json" -> respondJson("""{"id_str":"44196397"}""")
                            "/1.1/account/settings.json" -> respondJson("""{"errors":[{"code":88,"message":"Rate limit exceeded"}]}""", HttpStatusCode.TooManyRequests)
                            else -> error("Unexpected endpoint: ${request.url.encodedPath}")
                        }
                    },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                val error =
                    assertFailsWith<IllegalStateException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { throw refreshError },
                        ).saveProfile(
                            draft = draft,
                            submission =
                                AccountProfileSubmission(
                                    bio = "Updated bio",
                                    fieldValues = mapOf("protected" to AccountEditFieldValue.Toggle(true)),
                                ),
                        )
                    }

                assertContains(error.message.orEmpty(), "429")
                assertContains(error.message.orEmpty(), "Rate limit exceeded")
                assertTrue(error.suppressedExceptions.contains(refreshError))
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileFirstStepFailureDoesNotRefreshCacheAndSurfacesErrorDetails() =
        runTest {
            var refreshCount = 0
            val client =
                newClient(
                    MockEngine {
                        respondJson(
                            """{"errors":[{"code":120,"message":"Account update failed: Description is too long."}]}""",
                            HttpStatusCode.BadRequest,
                        )
                    },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                val error =
                    assertFailsWith<IllegalStateException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { refreshCount += 1 },
                        ).saveProfile(
                            draft = draft,
                            submission = AccountProfileSubmission(bio = "Changed"),
                        )
                    }

                assertContains(error.message.orEmpty(), "400")
                assertContains(error.message.orEmpty(), "Account update failed: Description is too long.")
                assertContains(error.message.orEmpty(), "120")
                assertEquals(0, refreshCount)
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfilePropagatesCancellationExceptionFromRefresh() =
        runTest {
            val cancellation = CancellationException("cancelled")
            val client =
                newClient(
                    MockEngine { respondJson("""{"id_str":"44196397"}""") },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                val thrown =
                    assertFailsWith<CancellationException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { throw cancellation },
                        ).saveProfile(
                            draft = draft,
                            submission = AccountProfileSubmission(bio = "Changed"),
                        )
                    }
                assertSame(cancellation, thrown)
            } finally {
                client.close()
            }
        }

    @Test
    fun saveProfileRejectsBlankDisplayNameChangeBeforeAnyHttpCall() =
        runTest {
            var refreshCount = 0
            val client =
                newClient(
                    MockEngine { error("No request should be sent for blank display name") },
                )
            try {
                val draft = loadDraftFrom(baselineUserJson())
                assertFailsWith<IllegalArgumentException> {
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshCount += 1 },
                    ).saveProfile(
                        draft = draft,
                        submission = AccountProfileSubmission(displayName = "   "),
                    )
                }
                assertEquals(0, refreshCount)
            } finally {
                client.close()
            }
        }

    @Test
    fun xqtDataSourceExposesAccountSettingsCapability() =
        runTest {
            val source =
                XQTDataSource(
                    accountKey = accountKey,
                    sourceCredentialFlow = flowOf(XQTCredential(chocolate = "")),
                )
            val settingsSource = assertIs<AccountSettingsDataSource>(source)
            val availability = settingsSource.accountSettingsCapability.availability.first()
            assertEquals(
                AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                availability,
            )
            assertTrue(settingsSource.accountSettingsCapability.settingEntries.first().isEmpty())
            val testClient = newClient(MockEngine { respondJson("{}") })
            try {
                val capability =
                    XQTAccountSettingsCapability(
                        profileEditorFactory = { createEditor(testClient) },
                    )
                assertEquals(
                    AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                    capability.availability.first(),
                )
                assertNotNull(capability.profileEditor)
            } finally {
                testClient.close()
            }
        }

    private suspend fun loadDraftFrom(userJson: String): AccountProfileDraft {
        val client =
            newClient(
                MockEngine {
                    respondJson(userResult(userJson))
                },
            )
        return try {
            createEditor(client).loadDraft()
        } finally {
            client.close()
        }
    }

    private fun baselineUserJson(): String =
        """
        {
          "__typename": "User",
          "rest_id": "44196397",
          "legacy": {
            "name": "Alice",
            "screen_name": "alice",
            "description": "Initial bio",
            "location": "Tokyo",
            "url": "https://t.co/short123",
            "protected": false,
            "profile_image_url_https": "https://pbs.twimg.com/profile_images/1/avatar_normal.jpg",
            "profile_banner_url": "https://pbs.twimg.com/profile_banners/1/123",
            "entities": {
              "url": {
                "urls": [
                  {
                    "url": "https://t.co/short123",
                    "expanded_url": "https://flare.app",
                    "display_url": "flare.app",
                    "indices": [0, 23]
                  }
                ]
              }
            }
          }
        }
        """.trimIndent()

    private fun newClient(engine: MockEngine): HttpClient =
        HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) { nullableFallbackJson(XQT_JSON) }
        }

    private fun createEditor(
        client: HttpClient,
        imageCompressor: ImageCompressor = PassthroughImageCompressor,
        onProfileUpdated: suspend () -> Unit = {},
    ): XQTAccountProfileEditor {
        val ktorfit =
            ktorfit {
                baseUrl("https://api.x.com/")
                httpClient(client)
                converterFactories(ResponseConverterFactory())
            }
        return XQTAccountProfileEditor(
            accountKey = accountKey,
            userApi = ktorfit.createUserApi(),
            v11PostApi = ktorfit.createV11PostApi(),
            imageCompressor = imageCompressor,
            onProfileUpdated = onProfileUpdated,
        )
    }

    private fun HttpRequestData.formParams(): Parameters = assertIs<FormDataContent>(body).formData

    private fun MockRequestHandleScope.respondJson(
        json: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(
        content = json,
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )

    private fun userResult(user: String): String = """{"data":{"user":{"result":$user}}}"""

    private fun AccountProfileDraft.textField(id: String): AccountEditField.Text? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.Text>()
            .firstOrNull { it.id == id }

    private fun AccountProfileDraft.toggleField(id: String): AccountEditField.Toggle? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.Toggle>()
            .firstOrNull { it.id == id }

    private object PassthroughImageCompressor : ImageCompressor {
        override suspend fun compress(
            imageBytes: ByteArray,
            maxSize: Long,
            maxDimensions: Pair<Int, Int>,
        ): ByteArray = imageBytes
    }
}
