package dev.dimension.flare.data.datasource.mastodon

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsDataSource
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.data.datasource.pleroma.PleromaDataSource
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.mastodon.MastodonCredentialsUpdate
import dev.dimension.flare.data.network.mastodon.MastodonException
import dev.dimension.flare.data.network.mastodon.api.AccountResources
import dev.dimension.flare.data.network.mastodon.api.createAccountResources
import dev.dimension.flare.data.network.mastodon.installMastodonErrorHandler
import dev.dimension.flare.data.network.mastodon.updateCredentialsMultipart
import dev.dimension.flare.data.platform.MastodonCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiProfile
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MastodonAccountProfileEditorTest {
    private val host = "example.social"
    private val accountKey = MicroBlogKey("42", host)

    @Test
    fun loadDraftUsesRawSourceNoteAndFieldsAndExposesExpectedSchema() =
        runTest {
            val engine =
                MockEngine { request ->
                    assertEquals(HttpMethod.Get, request.method)
                    assertEquals("/api/v1/accounts/verify_credentials", request.url.encodedPath)
                    respondJson(
                        """
                        {
                          "id": "42",
                          "username": "alice",
                          "acct": "alice",
                          "display_name": "Alice",
                          "locked": true,
                          "bot": false,
                          "discoverable": true,
                          "note": "<p>Hello &amp; <a href=\"https://a.com\">link</a></p>",
                          "url": "https://$host/@alice",
                          "avatar": "https://$host/avatar.png",
                          "header": "https://$host/header.png",
                          "fields": [
                            {"name": "Web", "value": "<a href=\"https://a.com\">a.com</a>"}
                          ],
                          "source": {
                            "privacy": "unlisted",
                            "sensitive": true,
                            "note": "Hello & https://a.com",
                            "fields": [
                              {"name": "Web", "value": "https://a.com", "verified_at": "2026-01-01T00:00:00.000Z"}
                            ]
                          }
                        }
                        """.trimIndent(),
                    )
                }

            newClient(engine).use { client ->
                val editor = editor(client)
                val draft = editor.loadDraft()

                val displayName = assertNotNull(draft.displayName)
                assertEquals("Alice", displayName.value)
                assertEquals(30, displayName.maxLength)
                assertEquals(TextLengthMode.CodePoints, displayName.lengthMode)
                assertTrue(displayName.allowBlank)

                val bio = assertNotNull(draft.bio)
                assertEquals("Hello & https://a.com", bio.value)
                assertEquals(500, bio.maxLength)
                assertEquals(TextLengthMode.CodePoints, bio.lengthMode)
                assertTrue(bio.allowBlank)

                val avatar = assertNotNull(draft.avatar)
                assertEquals("https://$host/avatar.png", avatar.currentUrl)
                assertEquals(ProxyRef.forAccount(accountKey), avatar.currentImage?.proxy)
                assertTrue(avatar.supportsUpload)
                assertTrue(avatar.canRemove)
                assertFalse(avatar.supportsUrlInput)
                assertEquals(2L * 1024 * 1024, avatar.maxSizeBytes)
                assertEquals(
                    ComposeConfig.Media.Compression(maxSizeBytes = 2L * 1024 * 1024, maxWidth = 1024, maxHeight = 1024),
                    avatar.compression,
                )

                val banner = assertNotNull(draft.banner)
                assertEquals("https://$host/header.png", banner.currentUrl)
                assertEquals(ProxyRef.forAccount(accountKey), banner.currentImage?.proxy)
                assertTrue(banner.supportsUpload)
                assertTrue(banner.canRemove)
                assertFalse(banner.supportsUrlInput)
                assertEquals(2L * 1024 * 1024, banner.maxSizeBytes)
                assertEquals(
                    ComposeConfig.Media.Compression(maxSizeBytes = 2L * 1024 * 1024, maxWidth = 2048, maxHeight = 1024),
                    banner.compression,
                )

                val fields = draft.sections.flatMap { it.fields }.associateBy { it.id }
                val profileFields = assertIs<AccountEditField.KeyValueList>(fields["fields"])
                assertEquals(4, profileFields.maxItems)
                assertEquals(255, profileFields.maxKeyLength)
                assertEquals(255, profileFields.maxValueLength)
                assertEquals(listOf(AccountEditField.KeyValueList.Entry("Web", "https://a.com")), profileFields.items)

                assertEquals(true, assertIs<AccountEditField.Toggle>(fields["locked"]).value)
                assertEquals(false, assertIs<AccountEditField.Toggle>(fields["bot"]).value)
                assertEquals(true, assertIs<AccountEditField.Toggle>(fields["discoverable"]).value)

                val privacy = assertIs<AccountEditField.SingleSelect>(fields["default_privacy"])
                assertEquals("unlisted", privacy.selectedId)
                assertFalse(privacy.allowNone)
                assertEquals(listOf("public", "unlisted", "private"), privacy.options.map { it.id })

                assertEquals(true, assertIs<AccountEditField.Toggle>(fields["default_sensitive"]).value)
            }
        }

    @Test
    fun loadDraftFallsBackToStrippedHtmlWhenSourceFieldsOrNoteMissing() =
        runTest {
            val engine =
                MockEngine {
                    respondJson(
                        """
                        {
                          "id": "42",
                          "username": "alice",
                          "note": "<p>Line 1<br>Line 2 &amp; more</p><p>Line 3</p>",
                          "fields": [
                            {
                              "name": "Site",
                              "value": "<a href=\"https://a.com\"><span class=\"invisible\">https://</span><span>a.com</span></a>"
                            }
                          ],
                          "source": {
                            "privacy": "private",
                            "sensitive": false,
                            "note": null,
                            "fields": null
                          }
                        }
                        """.trimIndent(),
                    )
                }

            newClient(engine).use { client ->
                val draft = editor(client).loadDraft()

                assertEquals("Line 1\nLine 2 & more\nLine 3", draft.bio?.value)
                val profileFields = assertIs<AccountEditField.KeyValueList>(draft.findField("fields"))
                assertEquals(listOf(AccountEditField.KeyValueList.Entry("Site", "https://a.com")), profileFields.items)
                assertEquals("private", assertIs<AccountEditField.SingleSelect>(draft.findField("default_privacy")).selectedId)
            }
        }

    @Test
    fun loadDraftFallsBackWhenSourceFieldsContainsOnlyMalformedElements() =
        runTest {
            val engine =
                MockEngine {
                    respondJson(
                        """
                        {
                          "id": "42",
                          "username": "alice",
                          "fields": [
                            {"name": "Blog", "value": "<a href=\"https://blog.example\">blog.example</a>"}
                          ],
                          "source": {
                            "fields": ["unexpected"]
                          }
                        }
                        """.trimIndent(),
                    )
                }

            newClient(engine).use { client ->
                val draft = editor(client).loadDraft()
                val profileFields = assertIs<AccountEditField.KeyValueList>(draft.findField("fields"))
                assertEquals(listOf(AccountEditField.KeyValueList.Entry("Blog", "blog.example")), profileFields.items)
            }
        }

    @Test
    fun loadDraftPreservesUnknownSourcePrivacyAndOmitsItOnPatchUntilChanged() =
        runTest {
            for (unknownPrivacy in listOf("direct", "local")) {
                var capturedParts: List<MultipartPart> = emptyList()
                val engine =
                    MockEngine { request ->
                        when (request.url.encodedPath) {
                            "/api/v1/accounts/verify_credentials" -> {
                                respondJson(
                                    """
                                    {
                                      "id": "42",
                                      "username": "alice",
                                      "display_name": "Alice",
                                      "source": {
                                        "privacy": "$unknownPrivacy",
                                        "sensitive": false,
                                        "note": "Hello"
                                      }
                                    }
                                    """.trimIndent(),
                                )
                            }

                            "/api/v1/accounts/update_credentials" -> {
                                capturedParts = request.multipartParts()
                                respondJson("""{"id": "42", "username": "alice", "display_name": "Alice 2"}""")
                            }

                            else -> {
                                error("Unexpected path: ${request.url.encodedPath}")
                            }
                        }
                    }

                newClient(engine).use { client ->
                    val editor = editor(client)
                    val draft = editor.loadDraft()
                    val privacy = assertIs<AccountEditField.SingleSelect>(draft.findField("default_privacy"))
                    assertNull(privacy.selectedId)
                    assertTrue(privacy.allowNone)

                    // Saving unrelated edits leaves source[privacy] omitted so the server preserves unknown privacy.
                    editor.saveProfile(
                        draft = draft,
                        submission =
                            AccountProfileSubmission(
                                displayName = "Alice 2",
                                bio = "Hello",
                                fieldValues =
                                    mapOf(
                                        "default_privacy" to AccountEditFieldValue.SingleSelect(null),
                                    ),
                            ),
                    )
                    assertNull(capturedParts.firstOrNull { it.name == "source[privacy]" })

                    // Explicitly selecting a known option sends source[privacy].
                    editor.saveProfile(
                        draft = draft,
                        submission =
                            AccountProfileSubmission(
                                displayName = "Alice 2",
                                bio = "Hello",
                                fieldValues =
                                    mapOf(
                                        "default_privacy" to AccountEditFieldValue.SingleSelect("unlisted"),
                                    ),
                            ),
                    )
                    assertEquals("unlisted", capturedParts.firstOrNull { it.name == "source[privacy]" }?.text)
                }
            }
        }

    @Test
    fun loadDraftUsesSafeDefaultsWhenSourceIsAbsent() =
        runTest {
            val engine =
                MockEngine {
                    respondJson("""{"id": "42", "username": "alice"}""")
                }

            newClient(engine).use { client ->
                val draft = editor(client).loadDraft()

                assertEquals("", draft.displayName?.value)
                assertEquals("", draft.bio?.value)
                assertNull(draft.avatar?.currentImage)
                assertNull(draft.banner?.currentImage)
                assertTrue(assertIs<AccountEditField.KeyValueList>(draft.findField("fields")).items.isEmpty())
                assertFalse(assertIs<AccountEditField.Toggle>(draft.findField("locked")).value)
                assertFalse(assertIs<AccountEditField.Toggle>(draft.findField("bot")).value)
                assertFalse(assertIs<AccountEditField.Toggle>(draft.findField("discoverable")).value)
                assertEquals("public", assertIs<AccountEditField.SingleSelect>(draft.findField("default_privacy")).selectedId)
                assertFalse(assertIs<AccountEditField.Toggle>(draft.findField("default_sensitive")).value)
            }
        }

    @Test
    fun saveProfileSendsMultipartPatchAndUpdatesProfileCallback() =
        runTest {
            var capturedParts: List<MultipartPart> = emptyList()
            var updatedProfile: UiProfile? = null
            val engine =
                MockEngine { request ->
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("/api/v1/accounts/update_credentials", request.url.encodedPath)
                    capturedParts = request.multipartParts()
                    respondJson(
                        """
                        {
                          "id": "42",
                          "username": "alice",
                          "acct": "alice",
                          "display_name": "Alice Updated",
                          "avatar": "https://$host/new-avatar.png",
                          "locked": true,
                          "bot": true,
                          "discoverable": false
                        }
                        """.trimIndent(),
                    )
                }

            newClient(engine).use { client ->
                val editor = editor(client, onProfileUpdated = { updatedProfile = it })
                val submission =
                    AccountProfileSubmission(
                        avatar = ProfileImageChange.Unchanged,
                        banner = ProfileImageChange.Unchanged,
                        displayName = "Alice Updated",
                        bio = "Updated bio",
                        fieldValues =
                            mapOf(
                                "locked" to AccountEditFieldValue.Toggle(true),
                                "bot" to AccountEditFieldValue.Toggle(true),
                                "discoverable" to AccountEditFieldValue.Toggle(false),
                                "default_privacy" to AccountEditFieldValue.SingleSelect("private"),
                                "default_sensitive" to AccountEditFieldValue.Toggle(true),
                                "fields" to
                                    AccountEditFieldValue.KeyValueList(
                                        listOf(
                                            AccountEditField.KeyValueList.Entry("Web", "https://a.com"),
                                            AccountEditField.KeyValueList.Entry("Code", "https://git.example/alice"),
                                        ),
                                    ),
                            ),
                    )

                editor.saveProfile(draftWithFields(listOf(AccountEditField.KeyValueList.Entry("Old", "https://old.example"))), submission)

                val byName = capturedParts.associateBy { it.name }
                assertEquals("Alice Updated", byName["display_name"]?.text)
                assertEquals("Updated bio", byName["note"]?.text)
                assertEquals("true", byName["locked"]?.text)
                assertEquals("true", byName["bot"]?.text)
                assertEquals("false", byName["discoverable"]?.text)
                assertEquals("private", byName["source[privacy]"]?.text)
                assertEquals("true", byName["source[sensitive]"]?.text)
                assertEquals("Web", byName["fields_attributes[0][name]"]?.text)
                assertEquals("https://a.com", byName["fields_attributes[0][value]"]?.text)
                assertEquals("Code", byName["fields_attributes[1][name]"]?.text)
                assertEquals("https://git.example/alice", byName["fields_attributes[1][value]"]?.text)
                assertNull(byName["avatar"])
                assertNull(byName["header"])

                val profile = assertNotNull(updatedProfile)
                assertEquals(accountKey, profile.key)
                assertEquals("Alice Updated", profile.name.raw)
                assertEquals(ProxyRef.forAccount(accountKey), profile.avatar?.proxy)
            }
        }

    @Test
    fun saveProfileClearsFieldsWhenDraftPreviouslyHadFields() =
        runTest {
            var capturedParts: List<MultipartPart> = emptyList()
            val engine =
                MockEngine { request ->
                    capturedParts = request.multipartParts()
                    respondJson("""{"id": "42", "username": "alice"}""")
                }

            newClient(engine).use { client ->
                editor(client).saveProfile(
                    draft = draftWithFields(listOf(AccountEditField.KeyValueList.Entry("Web", "https://a.com"))),
                    submission =
                        AccountProfileSubmission(
                            fieldValues = mapOf("fields" to AccountEditFieldValue.KeyValueList(emptyList())),
                        ),
                )

                val byName = capturedParts.associateBy { it.name }
                assertEquals("", byName["fields_attributes[0][name]"]?.text)
                assertEquals("", byName["fields_attributes[0][value]"]?.text)
            }
        }

    @Test
    fun saveProfileOmitsFieldsAttributesWhenDraftHadNoFieldsAndSubmissionIsEmpty() =
        runTest {
            var capturedParts: List<MultipartPart> = emptyList()
            val engine =
                MockEngine { request ->
                    capturedParts = request.multipartParts()
                    respondJson("""{"id": "42", "username": "alice"}""")
                }

            newClient(engine).use { client ->
                editor(client).saveProfile(
                    draft = draftWithFields(emptyList()),
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice",
                            fieldValues = mapOf("fields" to AccountEditFieldValue.KeyValueList(emptyList())),
                        ),
                )

                assertTrue(capturedParts.none { it.name.startsWith("fields_attributes") })
            }
        }

    @Test
    fun prepareProfileImageCompressesWithSlotLimitsAndRejectsInvalidMedia() =
        runTest {
            val recorded = mutableListOf<Pair<Long, Pair<Int, Int>>>()
            val compressedBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3)
            val compressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray {
                        recorded += maxSize to maxDimensions
                        return compressedBytes
                    }
                }
            val rawImage = UploadMedia.fromBytes("avatar.png", byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 9, 9), "image/png")

            val avatar = rawImage.prepareProfileImage(compressor, MASTODON_AVATAR_COMPRESSION)
            val banner = rawImage.prepareProfileImage(compressor, MASTODON_BANNER_COMPRESSION)

            assertEquals(
                listOf(
                    (2L * 1024 * 1024) to (1024 to 1024),
                    (2L * 1024 * 1024) to (2048 to 1024),
                ),
                recorded,
            )
            assertEquals(compressedBytes.size.toLong(), avatar.size)
            assertEquals(compressedBytes.size.toLong(), banner.size)

            val video = UploadMedia.fromBytes("clip.mp4", byteArrayOf(0, 0, 0, 20) + "ftypisom".encodeToByteArray(), "video/mp4")
            assertFailsWith<IllegalArgumentException> {
                video.prepareProfileImage(compressor, MASTODON_AVATAR_COMPRESSION)
            }

            val oversizedGif = UploadMedia.fromBytes("anim.gif", "GIF89a".encodeToByteArray() + ByteArray(2 * 1024 * 1024), "image/gif")
            assertFailsWith<IllegalArgumentException> {
                oversizedGif.prepareProfileImage(compressor, MASTODON_AVATAR_COMPRESSION)
            }
        }

    @Test
    fun updateCredentialsMultipartAttachesAvatarAndHeaderFilesOnlyWhenProvided() =
        runTest {
            val avatarBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 1, 2, 3, 4)
            val headerBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 5, 6, 7, 8)
            var capturedParts: List<MultipartPart> = emptyList()
            val engine =
                MockEngine { request ->
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("/api/v1/accounts/update_credentials", request.url.encodedPath)
                    capturedParts = request.multipartParts()
                    respondJson("""{"id": "42", "username": "alice"}""")
                }

            newClient(engine).use { client ->
                val resources = accountResources(client)
                resources.updateCredentialsMultipart(
                    MastodonCredentialsUpdate(
                        displayName = "Alice",
                        avatar = UploadMedia.fromBytes("avatar.png", avatarBytes, "image/png"),
                        header = UploadMedia.fromBytes("header.png", headerBytes, "image/png"),
                        clearAvatar = true,
                    ),
                )

                val byName = capturedParts.associateBy { it.name }
                assertEquals("Alice", byName["display_name"]?.text)
                val avatarPart = assertNotNull(byName["avatar"])
                assertEquals("avatar.png", avatarPart.filename)
                assertEquals("image/png", avatarPart.contentType)
                assertContentEquals(avatarBytes, avatarPart.bytes)

                val headerPart = assertNotNull(byName["header"])
                assertEquals("header.png", headerPart.filename)
                assertEquals("image/png", headerPart.contentType)
                assertContentEquals(headerBytes, headerPart.bytes)
            }
        }

    @Test
    fun saveProfileRemoveAvatarAndHeaderUsesDeleteEndpointsWithoutRedundantPatch() =
        runTest {
            val calls = mutableListOf<String>()
            var updatedProfile: UiProfile? = null
            val engine =
                MockEngine { request ->
                    calls += "${request.method.value} ${request.url.encodedPath}"
                    respondJson("""{"id": "42", "username": "alice"}""")
                }

            newClient(engine).use { client ->
                editor(client, onProfileUpdated = { updatedProfile = it }).saveProfile(
                    draft = draftWithFields(emptyList()),
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Remove,
                            banner = ProfileImageChange.Remove,
                        ),
                )

                assertEquals(
                    listOf(
                        "DELETE /api/v1/profile/avatar",
                        "DELETE /api/v1/profile/header",
                    ),
                    calls,
                )
                assertEquals(accountKey, updatedProfile?.key)
            }
        }

    @Test
    fun saveProfileRemoveFallsBackToEmptyPatchPartsOnJson404And405() =
        runTest {
            val calls = mutableListOf<String>()
            var patchParts: List<MultipartPart> = emptyList()
            var updatedProfile: UiProfile? = null
            val engine =
                MockEngine { request ->
                    calls += "${request.method.value} ${request.url.encodedPath}"
                    when (request.url.encodedPath) {
                        "/api/v1/profile/avatar" -> {
                            respondJson("""{"error":"Record not found"}""", HttpStatusCode.NotFound)
                        }

                        "/api/v1/profile/header" -> {
                            respondJson("""{"error":"Method not allowed"}""", HttpStatusCode.MethodNotAllowed)
                        }

                        "/api/v1/accounts/update_credentials" -> {
                            patchParts = request.multipartParts()
                            respondJson("""{"id": "42", "username": "alice", "display_name": "Alice"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.method} ${request.url.encodedPath}")
                        }
                    }
                }

            newClient(engine).use { client ->
                editor(client, onProfileUpdated = { updatedProfile = it }).saveProfile(
                    draft = draftWithFields(emptyList()),
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Remove,
                            banner = ProfileImageChange.Remove,
                            displayName = "Alice",
                        ),
                )

                assertEquals(
                    listOf(
                        "DELETE /api/v1/profile/avatar",
                        "DELETE /api/v1/profile/header",
                        "PATCH /api/v1/accounts/update_credentials",
                    ),
                    calls,
                )
                val byName = patchParts.associateBy { it.name }
                assertEquals("", byName["avatar"]?.text)
                assertEquals("", byName["header"]?.text)
                assertEquals("Alice", byName["display_name"]?.text)
                assertEquals(accountKey, updatedProfile?.key)
            }
        }

    @Test
    fun saveProfileRemoveFallsBackToEmptyPatchPartsOnPlainText404And405() =
        runTest {
            var patchParts: List<MultipartPart> = emptyList()
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/v1/profile/avatar" -> {
                            respond("<html>404 Not Found</html>", HttpStatusCode.NotFound)
                        }

                        "/api/v1/profile/header" -> {
                            respond("", HttpStatusCode.MethodNotAllowed)
                        }

                        "/api/v1/accounts/update_credentials" -> {
                            patchParts = request.multipartParts()
                            respondJson("""{"id": "42", "username": "alice"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.method} ${request.url.encodedPath}")
                        }
                    }
                }

            newClient(engine).use { client ->
                editor(client).saveProfile(
                    draft = draftWithFields(emptyList()),
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Remove,
                            banner = ProfileImageChange.Remove,
                        ),
                )

                val byName = patchParts.associateBy { it.name }
                assertEquals("", byName["avatar"]?.text)
                assertEquals("", byName["header"]?.text)
            }
        }

    @Test
    fun saveProfileRemoveMixedDeleteSuccessAndFallback() =
        runTest {
            var patchParts: List<MultipartPart> = emptyList()
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/api/v1/profile/avatar" -> {
                            respondJson("""{"error":"Not found"}""", HttpStatusCode.NotFound)
                        }

                        "/api/v1/profile/header" -> {
                            respondJson("""{"id": "42", "username": "alice"}""")
                        }

                        "/api/v1/accounts/update_credentials" -> {
                            patchParts = request.multipartParts()
                            respondJson("""{"id": "42", "username": "alice", "display_name": "Updated"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.method} ${request.url.encodedPath}")
                        }
                    }
                }

            newClient(engine).use { client ->
                editor(client).saveProfile(
                    draft = draftWithFields(emptyList()),
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Remove,
                            banner = ProfileImageChange.Remove,
                            displayName = "Updated",
                        ),
                )

                val byName = patchParts.associateBy { it.name }
                assertEquals("Updated", byName["display_name"]?.text)
                assertEquals("", byName["avatar"]?.text)
                assertNull(byName["header"])
            }
        }

    @Test
    fun saveProfileRemoveDoesNotFallbackOnServerError500() =
        runTest {
            val calls = mutableListOf<String>()
            var updated = false
            val engine =
                MockEngine { request ->
                    calls += "${request.method.value} ${request.url.encodedPath}"
                    respondJson("""{"error":"Internal server error"}""", HttpStatusCode.InternalServerError)
                }

            newClient(engine).use { client ->
                val error =
                    assertFailsWith<MastodonException> {
                        editor(client, onProfileUpdated = { updated = true }).saveProfile(
                            draft = draftWithFields(emptyList()),
                            submission = AccountProfileSubmission(avatar = ProfileImageChange.Remove),
                        )
                    }
                assertEquals("Internal server error", error.error)
                assertEquals(500, error.statusCode)
                assertEquals(listOf("DELETE /api/v1/profile/avatar"), calls)
                assertFalse(updated)
            }
        }

    @Test
    fun capabilityReportsAvailabilityLazilyAndPleromaInheritsIt() =
        runTest {
            var factoryCalls = 0
            val engine = MockEngine { error("No network call expected") }
            newClient(engine).use { client ->
                val capability =
                    MastodonAccountSettingsCapability(
                        profileEditorFactory = {
                            factoryCalls++
                            editor(client)
                        },
                    )

                assertEquals(
                    AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                    capability.availability.first(),
                )
                assertTrue(capability.settingEntries.first().isEmpty())
                assertEquals(0, factoryCalls)
                assertNotNull(capability.profileEditor)
                assertEquals(1, factoryCalls)
            }

            val pleroma =
                PleromaDataSource(
                    accountKey = accountKey,
                    instance = host,
                    credentialFlow = flowOf(MastodonCredential(host, "token")),
                )
            assertIs<AccountSettingsDataSource>(pleroma)
            assertEquals(
                AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                pleroma.accountSettingsCapability.availability.first(),
            )
            assertTrue(pleroma.accountSettingsCapability.settingEntries.first().isEmpty())
        }

    private fun newClient(engine: MockEngine) =
        HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(JSON) }
            installMastodonErrorHandler()
        }

    private fun accountResources(client: HttpClient): AccountResources =
        ktorfit {
            baseUrl("https://$host/")
            httpClient(client)
            converterFactories(ResponseConverterFactory())
        }.createAccountResources()

    private fun editor(
        client: HttpClient,
        imageCompressor: ImageCompressor = PassthroughImageCompressor,
        onProfileUpdated: suspend (UiProfile) -> Unit = {},
    ) = MastodonAccountProfileEditor(
        accountKey = accountKey,
        resources = accountResources(client),
        imageCompressor = imageCompressor,
        onProfileUpdated = onProfileUpdated,
    )

    private fun draftWithFields(items: List<AccountEditField.KeyValueList.Entry>) =
        AccountProfileDraft(
            sections =
                kotlinx.collections.immutable.persistentListOf(
                    dev.dimension.flare.data.datasource.microblog.account.AccountEditSection(
                        id = "profile_fields",
                        fields =
                            kotlinx.collections.immutable.persistentListOf(
                                AccountEditField.KeyValueList(
                                    id = "fields",
                                    label = dev.dimension.flare.ui.model.UiText.Raw("Fields"),
                                    items = kotlinx.collections.immutable.persistentListOf(*items.toTypedArray()),
                                    maxItems = 4,
                                    maxKeyLength = 255,
                                    maxValueLength = 255,
                                ),
                            ),
                    ),
                ),
        )

    private fun AccountProfileDraft.findField(id: String): AccountEditField? =
        sections.flatMap { it.fields }.firstOrNull { it.id == id }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(
        json: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(
        content = json,
        status = status,
        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
    )

    private suspend fun HttpRequestData.multipartParts(): List<MultipartPart> {
        val content = assertIs<MultiPartFormDataContent>(body)
        val raw = content.readBody()
        val boundary = content.boundary
        val delimiter = "--$boundary".encodeToByteArray()
        val parts = mutableListOf<MultipartPart>()
        var index = raw.indexOf(delimiter, 0)
        while (index != -1) {
            var start = index + delimiter.size
            if (start + 1 < raw.size && raw[start] == '-'.code.toByte() && raw[start + 1] == '-'.code.toByte()) {
                break
            }
            if (start + 1 < raw.size && raw[start] == '\r'.code.toByte() && raw[start + 1] == '\n'.code.toByte()) {
                start += 2
            }
            val next = raw.indexOf(delimiter, start)
            if (next == -1) break
            var end = next
            if (end >= 2 && raw[end - 2] == '\r'.code.toByte() && raw[end - 1] == '\n'.code.toByte()) {
                end -= 2
            }
            val headerEnd = raw.indexOf("\r\n\r\n".encodeToByteArray(), start)
            check(headerEnd in start..end) { "Invalid multipart section" }
            val headerText = raw.copyOfRange(start, headerEnd).decodeToString()
            val payload = raw.copyOfRange(headerEnd + 4, end)
            val headers =
                headerText
                    .split("\r\n")
                    .mapNotNull { line ->
                        val sep = line.indexOf(':')
                        if (sep == -1) null else line.substring(0, sep).trim().lowercase() to line.substring(sep + 1).trim()
                    }.toMap()
            val disposition = headers["content-disposition"].orEmpty()
            val name = Regex("""name="([^"]*)"""").find(disposition)?.groupValues?.get(1).orEmpty()
            val filename = Regex("""filename="([^"]*)"""").find(disposition)?.groupValues?.get(1)
            parts +=
                MultipartPart(
                    name = name,
                    filename = filename,
                    contentType = headers["content-type"],
                    bytes = payload,
                )
            index = next
        }
        return parts
    }

    private suspend fun MultiPartFormDataContent.readBody(): ByteArray =
        coroutineScope {
            val channel = ByteChannel(autoFlush = true)
            launch {
                try {
                    writeTo(channel)
                } finally {
                    channel.flushAndClose()
                }
            }
            channel.readBuffer().readByteArray()
        }

    private fun ByteArray.indexOf(
        needle: ByteArray,
        fromIndex: Int,
    ): Int {
        outer@ for (i in fromIndex..(size - needle.size)) {
            for (j in needle.indices) {
                if (this[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private data class MultipartPart(
        val name: String,
        val filename: String?,
        val contentType: String?,
        val bytes: ByteArray,
    ) {
        val text: String get() = bytes.decodeToString()
    }

    private object PassthroughImageCompressor : ImageCompressor {
        override suspend fun compress(
            imageBytes: ByteArray,
            maxSize: Long,
            maxDimensions: Pair<Int, Int>,
        ): ByteArray = imageBytes
    }
}
