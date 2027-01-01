package dev.dimension.flare.data.datasource.misskey

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsDataSource
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.misskey.MisskeyService
import dev.dimension.flare.data.network.misskey.api.AccountApi
import dev.dimension.flare.data.network.misskey.api.createAccountApi
import dev.dimension.flare.data.network.misskey.api.model.DriveFile
import dev.dimension.flare.data.network.misskey.api.model.DriveFileProperties
import dev.dimension.flare.data.network.misskey.api.model.MisskeyException
import dev.dimension.flare.data.network.misskey.api.model.MisskeyMeProfile
import dev.dimension.flare.data.network.misskey.installMisskeyPlugins
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.asText
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.encodedPath
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MisskeyAccountProfileEditorTest {
    private val host = "misskey.test"
    private val accountKey = MicroBlogKey("me-id", host)
    private val accessToken = "test-token"

    @Test
    fun capabilityReportsProfileEditingAvailableWithoutNetworkCalls() =
        runTest {
            val capability =
                MisskeyAccountSettingsCapability(
                    profileEditorFactory = {
                        error("profileEditorFactory should not be invoked while reading availability")
                    },
                )

            assertEquals(
                AccountSettingsAvailability(
                    canEditProfile = true,
                    hasAccountSettings = false,
                ),
                capability.availability.first(),
            )
            assertTrue(capability.settingEntries.first().isEmpty())
        }

    @Test
    fun dataSourceImplementsAccountSettingsDataSource() =
        runTest {
            val dataSource =
                MisskeyDataSource(
                    accountKey = accountKey,
                    serviceProvider = lazy { MisskeyService(baseUrl = "https://$host/api/") },
                )

            assertIs<AccountSettingsDataSource>(dataSource)
            assertEquals(
                AccountSettingsAvailability(
                    canEditProfile = true,
                    hasAccountSettings = false,
                ),
                dataSource.accountSettingsCapability.availability.first(),
            )
            assertTrue(dataSource.accountSettingsCapability.settingEntries.first().isEmpty())
        }

    @Test
    fun loadDraftDeserializesMinimalProfileWithoutPinnedPageOrBackupCodes() =
        runTest {
            var requestBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("/api/i", request.url.encodedPath)
                    requestBody = request.jsonBody()
                    respondJson(
                        """
                        {
                          "id": "me-id",
                          "name": "Alice",
                          "username": "alice",
                          "description": "Hello Misskey",
                          "avatarUrl": "https://$host/avatar.png",
                          "bannerUrl": "https://$host/banner.png",
                          "fields": [
                            { "name": "Site", "value": "https://alice.test" }
                          ],
                          "isLocked": true,
                          "isBot": false,
                          "isCat": true,
                          "isExplorable": false,
                          "hideOnlineStatus": true,
                          "alwaysMarkNsfw": false
                        }
                        """.trimIndent(),
                    )
                }

            newClient(engine).use { client ->
                val draft = createEditor(client).loadDraft()

                assertEquals(
                    buildJsonObject { put("i", JsonPrimitive(accessToken)) },
                    requestBody,
                )

                val opaque = assertIs<MisskeyMeProfile>(draft.opaqueState)
                assertEquals("me-id", opaque.id)
                assertEquals("Alice", opaque.name)
                assertNull(opaque.location)
                assertNull(opaque.birthday)
                assertNull(opaque.avatarId)
                assertNull(opaque.bannerId)

                val banner = assertNotNull(draft.banner)
                assertEquals("https://$host/banner.png", banner.currentUrl)
                assertEquals(ProxyRef.forAccount(accountKey), banner.currentImage?.proxy)
                assertTrue(banner.supportsUpload)
                assertTrue(banner.canRemove)
                assertEquals(false, banner.supportsUrlInput)

                val avatar = assertNotNull(draft.avatar)
                assertEquals("https://$host/avatar.png", avatar.currentUrl)
                assertEquals(ProxyRef.forAccount(accountKey), avatar.currentImage?.proxy)
                assertTrue(avatar.supportsUpload)
                assertTrue(avatar.canRemove)
                assertEquals(false, avatar.supportsUrlInput)

                val displayName = assertNotNull(draft.displayName)
                assertEquals("Alice", displayName.value)
                assertEquals(50, displayName.maxLength)
                assertEquals(TextLengthMode.CodePoints, displayName.lengthMode)
                assertTrue(displayName.allowBlank)

                val bio = assertNotNull(draft.bio)
                assertEquals("Hello Misskey", bio.value)
                assertEquals(500, bio.maxLength)
                assertEquals(TextLengthMode.CodePoints, bio.lengthMode)
                assertTrue(bio.allowBlank)

                val allFields = draft.sections.flatMap { it.fields }.associateBy { it.id }

                val location = assertIs<AccountEditField.Text>(allFields["location"])
                assertEquals(UiStrings.AccountEditFieldLocation.asText(), location.label)
                assertEquals("", location.value)
                assertEquals(50, location.maxLength)
                assertEquals(TextLengthMode.CodePoints, location.lengthMode)
                assertEquals(AccountEditField.Text.InputKind.Plain, location.inputKind)

                val birthday = assertIs<AccountEditField.Text>(allFields["birthday"])
                assertEquals(UiStrings.AccountEditFieldBirthday.asText(), birthday.label)
                assertEquals("", birthday.value)
                assertEquals(UiText.Raw("YYYY-MM-DD"), birthday.placeholder)
                assertEquals(AccountEditField.Text.InputKind.Date, birthday.inputKind)

                val customFields = assertIs<AccountEditField.KeyValueList>(allFields["fields"])
                assertEquals(4, customFields.maxItems)
                assertEquals(
                    listOf(AccountEditField.KeyValueList.Entry(key = "Site", value = "https://alice.test")),
                    customFields.items,
                )

                assertEquals(true, assertIs<AccountEditField.Toggle>(allFields["is_locked"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["is_bot"]).value)
                assertEquals(true, assertIs<AccountEditField.Toggle>(allFields["is_cat"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["is_explorable"]).value)
                assertEquals(true, assertIs<AccountEditField.Toggle>(allFields["hide_online_status"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["always_mark_nsfw"]).value)
            }
        }

    @Test
    fun loadDraftHandlesMissingOptionalFieldsAndNullFieldsList() =
        runTest {
            val engine =
                MockEngine {
                    respondJson("""{ "id": "me-id", "fields": null }""")
                }

            newClient(engine).use { client ->
                val draft = createEditor(client).loadDraft()
                assertEquals("", draft.displayName?.value)
                assertEquals("", draft.bio?.value)
                assertNull(draft.avatar?.currentImage)
                assertNull(draft.banner?.currentImage)
                val allFields = draft.sections.flatMap { it.fields }.associateBy { it.id }
                assertTrue(assertIs<AccountEditField.KeyValueList>(allFields["fields"]).items.isEmpty())
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["is_locked"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["is_bot"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["is_cat"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["is_explorable"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["hide_online_status"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(allFields["always_mark_nsfw"]).value)
            }
        }

    @Test
    fun saveProfileEditingOnlyDisplayNameSendsOnlyNameKeyAndRefreshesProfile() =
        runTest {
            val events = mutableListOf<String>()
            var updateBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    events += "${request.method.value} ${request.url.encodedPath}"
                    when (request.url.encodedPath) {
                        "/api/i" -> respondJson(fullProfileJson())
                        "/api/i/update" -> {
                            updateBody = request.jsonBody()
                            respondJson(fullProfileJson(name = "New Name"))
                        }
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            newClient(engine).use { client ->
                val editor =
                    createEditor(
                        client = client,
                        onProfileUpdated = { events += "refresh" },
                    )
                val draft = editor.loadDraft()

                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "New Name",
                            bio = draft.bio?.value,
                            fieldValues = draft.currentFieldValues(),
                        ),
                )

                assertEquals(
                    buildJsonObject {
                        put("name", JsonPrimitive("New Name"))
                        put("i", JsonPrimitive(accessToken))
                    },
                    updateBody,
                )
                assertEquals(listOf("POST /api/i", "POST /api/i/update", "refresh"), events)
            }
        }

    @Test
    fun saveProfileClearingLocationAndRemovingAvatarSendsExplicitJsonNulls() =
        runTest {
            var updateBody: JsonObject? = null
            var refreshed = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/i" -> respondJson(minimalProfileWithLocationJson())
                        "/api/i/update" -> {
                            updateBody = request.jsonBody()
                            respondJson("""{ "id": "me-id" }""")
                        }
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            newClient(engine).use { client ->
                val editor =
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshed += 1 },
                    )
                val draft = editor.loadDraft()

                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Remove,
                            displayName = draft.displayName?.value,
                            bio = draft.bio?.value,
                            fieldValues =
                                draft.currentFieldValues() +
                                    ("location" to AccountEditFieldValue.Text("")),
                        ),
                )

                val sent = assertNotNull(updateBody)
                assertEquals(
                    buildJsonObject {
                        put("location", JsonNull)
                        put("avatarId", JsonNull)
                        put("i", JsonPrimitive(accessToken))
                    },
                    sent,
                )
                assertTrue(sent["location"] is JsonNull)
                assertTrue(sent["avatarId"] is JsonNull)
                assertEquals(1, refreshed)
            }
        }

    @Test
    fun saveProfileClearingOtherNullableTextFieldsAndRemovingBannerSendsJsonNulls() =
        runTest {
            var updateBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/i" -> respondJson(fullProfileJson())
                        "/api/i/update" -> {
                            updateBody = request.jsonBody()
                            respondJson("""{ "id": "me-id" }""")
                        }
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            newClient(engine).use { client ->
                val editor = createEditor(client)
                val draft = editor.loadDraft()

                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            banner = ProfileImageChange.Remove,
                            displayName = "",
                            bio = "   ",
                            fieldValues =
                                draft.currentFieldValues() +
                                    ("birthday" to AccountEditFieldValue.Text("  ")),
                        ),
                )

                assertEquals(
                    buildJsonObject {
                        put("name", JsonNull)
                        put("description", JsonNull)
                        put("birthday", JsonNull)
                        put("bannerId", JsonNull)
                        put("i", JsonPrimitive(accessToken))
                    },
                    updateBody,
                )
            }
        }

    @Test
    fun saveProfileSendsOnlyChangedTogglesAndFieldsAndSkipsBlankAddedFieldRow() =
        runTest {
            val updateBodies = mutableListOf<JsonObject>()
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/i" -> respondJson(fullProfileJson())
                        "/api/i/update" -> {
                            updateBodies += request.jsonBody()
                            respondJson("""{ "id": "me-id" }""")
                        }
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            newClient(engine).use { client ->
                val editor = createEditor(client)
                val draft = editor.loadDraft()

                // Adding only a blank row keeps fields unchanged and omits "fields".
                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            fieldValues =
                                mapOf(
                                    "is_locked" to AccountEditFieldValue.Toggle(true),
                                    "is_cat" to AccountEditFieldValue.Toggle(true),
                                    "fields" to
                                        AccountEditFieldValue.KeyValueList(
                                            listOf(
                                                AccountEditField.KeyValueList.Entry("Site", "https://alice.test"),
                                                AccountEditField.KeyValueList.Entry("  ", ""),
                                            ),
                                        ),
                                ),
                        ),
                )

                assertEquals(
                    buildJsonObject {
                        put("isLocked", JsonPrimitive(true))
                        put("isCat", JsonPrimitive(true))
                        put("i", JsonPrimitive(accessToken))
                    },
                    updateBodies[0],
                )

                // Clearing fields sends an explicit empty array.
                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            fieldValues =
                                mapOf(
                                    "fields" to AccountEditFieldValue.KeyValueList(emptyList()),
                                ),
                        ),
                )

                assertEquals(
                    buildJsonObject {
                        put("fields", buildJsonArray {})
                        put("i", JsonPrimitive(accessToken))
                    },
                    updateBodies[1],
                )
            }
        }

    @Test
    fun saveProfileSkipsNetworkCallAndRefreshWhenNothingChanged() =
        runTest {
            val requests = mutableListOf<String>()
            var refreshed = false
            val engine =
                MockEngine { request ->
                    requests += "${request.method.value} ${request.url.encodedPath}"
                    respondJson(fullProfileJson())
                }

            newClient(engine).use { client ->
                val editor =
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshed = true },
                    )
                val draft = editor.loadDraft()

                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = draft.displayName?.value,
                            bio = draft.bio?.value,
                            fieldValues = draft.currentFieldValues(),
                        ),
                )

                assertEquals(listOf("POST /api/i"), requests)
                assertEquals(false, refreshed)
            }
        }

    @Test
    fun saveProfileDiffsAgainstUpdatedDraftValuesWhenOpaqueStateIsStaleAfterFirstSave() =
        runTest {
            var updateBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/i" -> respondJson("""{ "id": "me-id" }""")
                        "/api/i/update" -> {
                            updateBody = request.jsonBody()
                            respondJson("""{ "id": "me-id" }""")
                        }
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            newClient(engine).use { client ->
                val editor = createEditor(client)
                val initialDraft = editor.loadDraft()
                // Simulates AccountEditPresenter.afterSave preserving initial opaqueState while updating displayName.
                val postSaveDraft =
                    initialDraft.copy(
                        displayName = initialDraft.displayName?.copy(value = "Alice"),
                    )

                editor.saveProfile(
                    draft = postSaveDraft,
                    submission = AccountProfileSubmission(displayName = ""),
                )

                assertEquals(
                    buildJsonObject {
                        put("name", JsonNull)
                        put("i", JsonPrimitive(accessToken))
                    },
                    updateBody,
                )
            }
        }

    @Test
    fun saveProfileDoesNotRefreshCacheWhenUpdateFails() =
        runTest {
            var refreshed = false
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/i" -> respondJson(fullProfileJson())
                        "/api/i/update" ->
                            respond(
                                content = """{"error":{"code":"INVALID_PARAM","message":"bad name","id":"err-1"}}""",
                                status = HttpStatusCode.BadRequest,
                                headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
                            )
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            newClient(engine).use { client ->
                val editor =
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshed = true },
                    )
                val draft = editor.loadDraft()

                assertFailsWith<MisskeyException> {
                    editor.saveProfile(
                        draft = draft,
                        submission = AccountProfileSubmission(displayName = "Rejected"),
                    )
                }
                assertEquals(false, refreshed)
            }
        }

    private fun fullProfileJson(name: String = "Alice"): String =
        """
        {
          "id": "me-id",
          "name": "$name",
          "username": "alice",
          "description": "Bio text",
          "location": "Tokyo",
          "birthday": "2000-01-02",
          "avatarUrl": "https://$host/avatar.png",
          "avatarId": "av-1",
          "bannerUrl": "https://$host/banner.png",
          "bannerId": "bn-1",
          "fields": [
            { "name": "Site", "value": "https://alice.test" }
          ],
          "isLocked": false,
          "isBot": false,
          "isCat": false,
          "isExplorable": true,
          "hideOnlineStatus": false,
          "alwaysMarkNsfw": false,
          "pinnedPage": { "id": "p1" },
          "twoFactorBackupCodes": "none"
        }
        """.trimIndent()

    private fun minimalProfileWithLocationJson(): String =
        """
        {
          "id": "me-id",
          "username": "alice",
          "location": "Tokyo",
          "fields": []
        }
        """.trimIndent()

    private fun AccountProfileDraft.currentFieldValues(): Map<String, AccountEditFieldValue> =
        buildMap {
            for (section in sections) {
                for (field in section.fields) {
                    put(
                        field.id,
                        when (field) {
                            is AccountEditField.Text -> AccountEditFieldValue.Text(field.value)
                            is AccountEditField.Toggle -> AccountEditFieldValue.Toggle(field.value)
                            is AccountEditField.KeyValueList -> AccountEditFieldValue.KeyValueList(field.items.toImmutableList())
                            is AccountEditField.SingleSelect -> AccountEditFieldValue.SingleSelect(field.selectedId)
                        },
                    )
                }
            }
        }

    private fun newClient(engine: MockEngine) =
        HttpClient(engine) {
            install(ContentNegotiation) { nullableFallbackJson(JSON) }
            installMisskeyPlugins(
                accountKey = accountKey,
                accessTokenFlow = flowOf(accessToken),
            )
        }

    private fun createEditor(
        client: HttpClient,
        uploadDriveFile: suspend (UploadMedia) -> DriveFile? = {
            DriveFile(
                id = "unused-id",
                createdAt = "2026-01-01T00:00:00Z",
                name = it.name,
                type = it.mimeType,
                md5 = "0",
                propertySize = it.size.toDouble(),
                isSensitive = false,
                properties = DriveFileProperties(),
            )
        },
        onProfileUpdated: suspend () -> Unit = {},
    ): MisskeyAccountProfileEditor {
        val accountApi: AccountApi =
            ktorfit {
                baseUrl("https://$host/api/")
                httpClient(client)
                converterFactories(ResponseConverterFactory())
            }.createAccountApi()
        return MisskeyAccountProfileEditor(
            accountKey = accountKey,
            accountApi = accountApi,
            uploadDriveFile = uploadDriveFile,
            imageCompressor = PassthroughImageCompressor,
            onProfileUpdated = onProfileUpdated,
        )
    }

    private fun HttpRequestData.jsonBody(): JsonObject {
        val textContent = assertIs<TextContent>(body)
        return JSON.parseToJsonElement(textContent.text).jsonObject
    }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(json: String) =
        respond(
            content = json,
            status = HttpStatusCode.OK,
            headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
        )

    private object PassthroughImageCompressor : ImageCompressor {
        override suspend fun compress(
            imageBytes: ByteArray,
            maxSize: Long,
            maxDimensions: Pair<Int, Int>,
        ): ByteArray = imageBytes
    }
}
