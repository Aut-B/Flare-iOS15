package dev.dimension.flare.data.datasource.bluesky

import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.christian.ozone.XrpcBlueskyApi
import sh.christian.ozone.api.Cid
import sh.christian.ozone.api.model.Blob
import sh.christian.ozone.api.model.BlobRef
import sh.christian.ozone.api.response.AtpException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlueskyAccountProfileEditorTest {
    private val did = "did:plc:alice"
    private val host = "bsky.social"
    private val accountKey = MicroBlogKey(did, host)
    private val json = Json { ignoreUnknownKeys = true }

    private val noOpCompressor =
        object : ImageCompressor {
            override suspend fun compress(
                imageBytes: ByteArray,
                maxSize: Long,
                maxDimensions: Pair<Int, Int>,
            ): ByteArray = imageBytes
        }

    @Test
    fun capabilityExposesEditableProfileWithNoExtraSettings() =
        runTest {
            var factoryCalls = 0
            val capability =
                BlueskyAccountSettingsCapability(
                    profileEditorFactory = {
                        factoryCalls += 1
                        createEditor(MockEngine { error("Unexpected request: ${it.url}") })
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

    @Test
    fun loadDraftReturnsGraphemeLimitsCompressionAndCdnUrls() =
        runTest {
            val avatarUrl = "https://cdn.bsky.app/img/avatar/plain/$did/bafy-avatar@jpeg"
            val bannerUrl = "https://cdn.bsky.app/img/banner/plain/$did/bafy-banner@jpeg"
            val getRecordStarted = CompletableDeferred<Unit>()
            val getProfileStarted = CompletableDeferred<Unit>()
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            assertEquals(did, request.url.parameters["repo"])
                            assertEquals("app.bsky.actor.profile", request.url.parameters["collection"])
                            assertEquals("self", request.url.parameters["rkey"])
                            getRecordStarted.complete(Unit)
                            getProfileStarted.await()
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": {
                                    "${'$'}type": "app.bsky.actor.profile",
                                    "displayName": "Old Name",
                                    "description": "Old Bio",
                                    "avatar": {
                                      "${'$'}type": "blob",
                                      "ref": {"${'$'}link": "bafy-avatar-blob"},
                                      "mimeType": "image/jpeg",
                                      "size": 123
                                    },
                                    "banner": {
                                      "${'$'}type": "blob",
                                      "ref": {"${'$'}link": "bafy-banner-blob"},
                                      "mimeType": "image/jpeg",
                                      "size": 456
                                    }
                                  }
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            assertEquals(did, request.url.parameters["actor"])
                            getProfileStarted.complete(Unit)
                            getRecordStarted.await()
                            respondJson(
                                profileJson(
                                    displayName = "Old Name",
                                    description = "Old Bio",
                                    avatar = avatarUrl,
                                    banner = bannerUrl,
                                ),
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val draft = createEditor(engine).loadDraft()

            assertEquals("bafy-old", draft.revision)
            val displayName = assertNotNull(draft.displayName)
            assertEquals("Old Name", displayName.value)
            assertEquals(64, displayName.maxLength)
            assertEquals(TextLengthMode.Graphemes, displayName.lengthMode)
            assertTrue(displayName.allowBlank)

            val bio = assertNotNull(draft.bio)
            assertEquals("Old Bio", bio.value)
            assertEquals(256, bio.maxLength)
            assertEquals(TextLengthMode.Graphemes, bio.lengthMode)
            assertTrue(bio.allowBlank)

            val expectedCompression =
                ComposeConfig.Media.Compression(
                    maxSizeBytes = 950L * 1024,
                    maxWidth = 2000,
                    maxHeight = 2000,
                )
            val avatar = assertNotNull(draft.avatar)
            assertEquals(avatarUrl, avatar.currentUrl)
            assertEquals(avatarUrl, avatar.currentImage?.url)
            assertTrue(avatar.supportsUpload)
            assertFalse(avatar.supportsUrlInput)
            assertTrue(avatar.canRemove)
            assertEquals(BLUESKY_SUPPORTED_IMAGE_INPUT_MIME_TYPES, avatar.supportedMimeTypes)
            assertEquals(950L * 1024, avatar.maxSizeBytes)
            assertEquals(expectedCompression, avatar.compression)

            val banner = assertNotNull(draft.banner)
            assertEquals(bannerUrl, banner.currentUrl)
            assertEquals(bannerUrl, banner.currentImage?.url)
            assertTrue(banner.supportsUpload)
            assertFalse(banner.supportsUrlInput)
            assertTrue(banner.canRemove)
            assertEquals(BLUESKY_SUPPORTED_IMAGE_INPUT_MIME_TYPES, banner.supportedMimeTypes)
            assertEquals(950L * 1024, banner.maxSizeBytes)
            assertEquals(expectedCompression, banner.compression)
        }

    @Test
    fun saveProfilePreservesUnknownFieldsAndSendsSwapRecord() =
        runTest {
            val pinnedPost =
                buildJsonObject {
                    put("uri", JsonPrimitive("at://$did/app.bsky.feed.post/123"))
                    put("cid", JsonPrimitive("bafy-post"))
                }
            val labels =
                buildJsonObject {
                    put("\$type", JsonPrimitive("com.atproto.label.defs#selfLabels"))
                    put("values", Json.parseToJsonElement("[]"))
                }
            val joinedViaStarterPack =
                buildJsonObject {
                    put("uri", JsonPrimitive("at://did:plc:bob/app.bsky.graph.starterpack/sp1"))
                    put("cid", JsonPrimitive("bafy-sp"))
                }
            val existingAvatar =
                buildJsonObject {
                    put("\$type", JsonPrimitive("blob"))
                    put("ref", buildJsonObject { put("\$link", JsonPrimitive("bafy-avatar-old")) })
                    put("mimeType", JsonPrimitive("image/jpeg"))
                    put("size", JsonPrimitive(111))
                }
            val existingBanner =
                buildJsonObject {
                    put("\$type", JsonPrimitive("blob"))
                    put("ref", buildJsonObject { put("\$link", JsonPrimitive("bafy-banner-old")) })
                    put("mimeType", JsonPrimitive("image/png"))
                    put("size", JsonPrimitive(222))
                }
            val rawRecord =
                buildJsonObject {
                    put("\$type", JsonPrimitive("app.bsky.actor.profile"))
                    put("displayName", JsonPrimitive("Old"))
                    put("description", JsonPrimitive("Bio"))
                    put("avatar", existingAvatar)
                    put("banner", existingBanner)
                    put("pinnedPost", pinnedPost)
                    put("joinedViaStarterPack", joinedViaStarterPack)
                    put("labels", labels)
                    put("createdAt", JsonPrimitive("2024-01-01T00:00:00Z"))
                }

            val events = mutableListOf<String>()
            var putBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    events += "${request.method.value} ${request.url.encodedPath}"
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": $rawRecord
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(
                                profileJson(
                                    displayName = "Old",
                                    description = "Bio",
                                    avatar = "https://cdn.bsky.app/avatar.jpg",
                                    banner = "https://cdn.bsky.app/banner.jpg",
                                ),
                            )
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            putBody = request.jsonBody()
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"bafy-new"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine, onProfileUpdated = { events += "refresh" })
            val draft = editor.loadDraft()
            events.clear()

            editor.saveProfile(
                draft = draft,
                submission =
                    AccountProfileSubmission(
                        displayName = "New Display Name",
                        bio = "Bio",
                    ),
            )

            assertEquals(listOf("POST /xrpc/com.atproto.repo.putRecord", "refresh"), events)
            val body = assertNotNull(putBody)
            assertEquals(did, body.getValue("repo").jsonPrimitive.content)
            assertEquals("app.bsky.actor.profile", body.getValue("collection").jsonPrimitive.content)
            assertEquals("self", body.getValue("rkey").jsonPrimitive.content)
            assertEquals("bafy-old", body.getValue("swapRecord").jsonPrimitive.content)

            val written = body.getValue("record").jsonObject
            assertEquals("app.bsky.actor.profile", written.getValue("\$type").jsonPrimitive.content)
            assertEquals("New Display Name", written.getValue("displayName").jsonPrimitive.content)
            assertEquals("Bio", written.getValue("description").jsonPrimitive.content)
            assertEquals(existingAvatar, written["avatar"])
            assertEquals(existingBanner, written["banner"])
            assertEquals(pinnedPost, written["pinnedPost"])
            assertEquals(joinedViaStarterPack, written["joinedViaStarterPack"])
            assertEquals(labels, written["labels"])
            assertEquals("2024-01-01T00:00:00Z", written.getValue("createdAt").jsonPrimitive.content)
        }

    @Test
    fun brandNewAccountOnRecordNotFoundInitializesEmptyDraftAndWritesWithoutSwapRecord() =
        runTest {
            var putBody: JsonObject? = null
            var refreshCount = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                body = """{"error":"RecordNotFound","message":"Could not locate record"}""",
                                status = HttpStatusCode.BadRequest,
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = null, description = null, avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            putBody = request.jsonBody()
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"bafy-first"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine, onProfileUpdated = { refreshCount += 1 })
            val draft = editor.loadDraft()

            assertNull(draft.revision)
            assertEquals("", draft.displayName?.value)
            assertEquals("", draft.bio?.value)
            assertNull(draft.avatar?.currentUrl)
            assertNull(draft.banner?.currentUrl)

            editor.saveProfile(
                draft = draft,
                submission = AccountProfileSubmission(),
            )

            val body = assertNotNull(putBody)
            assertNull(body["swapRecord"])
            val written = body.getValue("record").jsonObject
            assertEquals(buildJsonObject { put("\$type", JsonPrimitive("app.bsky.actor.profile")) }, written)
            assertEquals(1, refreshCount)
        }

    @Test
    fun nonRecordNotFoundErrorsFromGetRecordAreRethrown() =
        runTest {
            val cases =
                listOf(
                    HttpStatusCode.Unauthorized to """{"error":"AuthenticationRequired","message":"Expired token"}""",
                    HttpStatusCode.InternalServerError to """{"error":"InternalServerError","message":"Boom"}""",
                    HttpStatusCode.BadRequest to """{"error":"InvalidRequest","message":"Bad rkey"}""",
                    HttpStatusCode.NotFound to """{"error":"NotFound","message":"Wrong endpoint"}""",
                )

            for ((status, body) in cases) {
                val engine =
                    MockEngine { request ->
                        when (request.url.encodedPath) {
                            "/xrpc/com.atproto.repo.getRecord" -> {
                                respondJson(body, status)
                            }

                            "/xrpc/app.bsky.actor.getProfile" -> {
                                respondJson(profileJson(displayName = "Alice", description = "Hi", avatar = null, banner = null))
                            }

                            else -> {
                                error("Unexpected request: ${request.url.encodedPath}")
                            }
                        }
                    }

                val error = assertFailsWith<AtpException> { createEditor(engine).loadDraft() }
                assertEquals(status.value, error.statusCode.code)
            }

            val ioEngine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            throw IOException("offline")
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Alice", description = "Hi", avatar = null, banner = null))
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }
            assertFailsWith<IOException> { createEditor(ioEngine).loadDraft() }

            val cancelEngine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            throw CancellationException("cancelled")
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Alice", description = "Hi", avatar = null, banner = null))
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }
            assertFailsWith<CancellationException> { createEditor(cancelEngine).loadDraft() }
        }

    @Test
    fun removeBannerAndAvatarAndClearTextDropOptionalKeysWhilePreservingUnknownFields() =
        runTest {
            var putBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": {
                                    "${'$'}type": "app.bsky.actor.profile",
                                    "displayName": "Old",
                                    "description": "Bio",
                                    "avatar": {
                                      "${'$'}type": "blob",
                                      "ref": {"${'$'}link": "bafy-avatar-old"},
                                      "mimeType": "image/jpeg",
                                      "size": 111
                                    },
                                    "banner": {
                                      "${'$'}type": "blob",
                                      "ref": {"${'$'}link": "bafy-banner-old"},
                                      "mimeType": "image/jpeg",
                                      "size": 222
                                    },
                                    "createdAt": "2024-01-01T00:00:00Z"
                                  }
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(
                                profileJson(
                                    displayName = "Old",
                                    description = "Bio",
                                    avatar = "https://cdn.bsky.app/avatar.jpg",
                                    banner = "https://cdn.bsky.app/banner.jpg",
                                ),
                            )
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            putBody = request.jsonBody()
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"bafy-new"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine)
            val draft = editor.loadDraft()
            editor.saveProfile(
                draft = draft,
                submission =
                    AccountProfileSubmission(
                        banner = ProfileImageChange.Remove,
                        avatar = ProfileImageChange.Remove,
                        displayName = "",
                        bio = "   ",
                    ),
            )

            val written = assertNotNull(putBody).getValue("record").jsonObject
            assertEquals("app.bsky.actor.profile", written.getValue("\$type").jsonPrimitive.content)
            assertFalse(written.containsKey("banner"))
            assertFalse(written.containsKey("avatar"))
            assertFalse(written.containsKey("displayName"))
            assertFalse(written.containsKey("description"))
            assertEquals("2024-01-01T00:00:00Z", written.getValue("createdAt").jsonPrimitive.content)
        }

    @Test
    fun unchangedExistingProfileSkipsPutRecordAndMissingOpaqueStateFailsClosed() =
        runTest {
            var putCalls = 0
            var refreshCalls = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": {
                                    "${'$'}type": "app.bsky.actor.profile",
                                    "displayName": "Alice",
                                    "description": "Bio"
                                  }
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Alice", description = "Bio", avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            putCalls += 1
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"bafy-new"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine, onProfileUpdated = { refreshCalls += 1 })
            val draft = editor.loadDraft()
            editor.saveProfile(
                draft = draft,
                submission = AccountProfileSubmission(displayName = "Alice", bio = "Bio"),
            )
            assertEquals(0, putCalls)
            assertEquals(0, refreshCalls)

            assertFailsWith<IllegalStateException> {
                editor.saveProfile(
                    draft = AccountProfileDraft(),
                    submission = AccountProfileSubmission(displayName = "Oops"),
                )
            }
            assertEquals(0, putCalls)
            assertEquals(0, refreshCalls)
        }

    @Test
    fun prepareBlueskyProfileImageRejectsUnsupportedInputsAndNonJpegPngCompressedOutputs() =
        runTest {
            val pngBytes =
                byteArrayOf(
                    0x89.toByte(),
                    0x50,
                    0x4E,
                    0x47,
                    0x0D,
                    0x0A,
                    0x1A,
                    0x0A,
                    0x00,
                    0x00,
                    0x00,
                    0x0D,
                )
            val jpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10)
            val gifBytes = "GIF89a\u0001\u0000\u0001\u0000\u0000\u0000\u0000;".encodeToByteArray()
            val webpBytes = "RIFF\u0010\u0000\u0000\u0000WEBP".encodeToByteArray()
            val svgBytes = "<svg xmlns=\"http://www.w3.org/2000/svg\"></svg>".encodeToByteArray()

            val svgMedia = dev.dimension.flare.common.UploadMedia.fromBytes("avatar.svg", svgBytes, "image/svg+xml")
            assertFailsWith<IllegalArgumentException> {
                svgMedia.prepareBlueskyProfileImage(noOpCompressor)
            }

            val gifMedia = dev.dimension.flare.common.UploadMedia.fromBytes("avatar.gif", gifBytes, "image/gif")
            assertFailsWith<IllegalArgumentException> {
                gifMedia.prepareBlueskyProfileImage(noOpCompressor)
            }

            val gifOutputCompressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray = gifBytes
                }
            val pngMedia = dev.dimension.flare.common.UploadMedia.fromBytes("avatar.png", pngBytes, "image/png")
            assertFailsWith<IllegalArgumentException> {
                pngMedia.prepareBlueskyProfileImage(gifOutputCompressor)
            }

            val webpMedia = dev.dimension.flare.common.UploadMedia.fromBytes("avatar.webp", webpBytes, "image/webp")
            assertFailsWith<IllegalArgumentException> {
                webpMedia.prepareBlueskyProfileImage(noOpCompressor)
            }

            val jpegOutputCompressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray = jpegBytes
                }
            val prepared = webpMedia.prepareBlueskyProfileImage(jpegOutputCompressor)
            assertEquals("image/jpeg", prepared.mimeType)
        }

    @Test
    fun encodeBlobProducesSpecCompliantAtprotoJson() {
        val blob: Blob =
            Blob.StandardBlob(
                ref = BlobRef(Cid("bafkreigh2akiscaildcqabsyg3dfr6chu3fgpregiymsck7e7aqa4s52zy")),
                mimeType = "image/jpeg",
                size = 12_345L,
            )

        val encoded = blob.toProfileRecordBlobJson()

        assertEquals("blob", encoded.getValue("\$type").jsonPrimitive.content)
        assertEquals(
            "bafkreigh2akiscaildcqabsyg3dfr6chu3fgpregiymsck7e7aqa4s52zy",
            encoded
                .getValue("ref")
                .jsonObject
                .getValue("\$link")
                .jsonPrimitive
                .content,
        )
        assertEquals("image/jpeg", encoded.getValue("mimeType").jsonPrimitive.content)
        assertEquals("12345", encoded.getValue("size").jsonPrimitive.content)
    }

    @Test
    fun putRecordFailurePropagatesWithoutRefreshingProfile() =
        runTest {
            var refreshCalls = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": {"${'$'}type": "app.bsky.actor.profile", "displayName": "Old"}
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Old", description = null, avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            respondJson(
                                body = """{"error":"InvalidSwap","message":"Record was updated concurrently"}""",
                                status = HttpStatusCode.BadRequest,
                            )
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine, onProfileUpdated = { refreshCalls += 1 })
            val draft = editor.loadDraft()
            val error =
                assertFailsWith<AtpException> {
                    editor.saveProfile(draft, AccountProfileSubmission(displayName = "New"))
                }
            assertEquals("InvalidSwap", error.error?.error)
            assertEquals(0, refreshCalls)
        }

    @Test
    fun queuedSavesWithSameInitialCidReconcileRecordAndSwapCid() =
        runTest {
            val pinnedPost =
                buildJsonObject {
                    put("uri", JsonPrimitive("at://$did/app.bsky.feed.post/123"))
                    put("cid", JsonPrimitive("bafy-post"))
                }
            val existingAvatar =
                buildJsonObject {
                    put("\$type", JsonPrimitive("blob"))
                    put("ref", buildJsonObject { put("\$link", JsonPrimitive("bafy-avatar-old")) })
                    put("mimeType", JsonPrimitive("image/jpeg"))
                    put("size", JsonPrimitive(111))
                }
            val rawRecord =
                buildJsonObject {
                    put("\$type", JsonPrimitive("app.bsky.actor.profile"))
                    put("displayName", JsonPrimitive("Old Name"))
                    put("description", JsonPrimitive("Old Bio"))
                    put("avatar", existingAvatar)
                    put("pinnedPost", pinnedPost)
                }

            val putBodies = mutableListOf<JsonObject>()
            var currentServerCid = "bafy-c0"
            var nextCidCounter = 1
            var refreshCalls = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "$currentServerCid",
                                  "value": $rawRecord
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(
                                profileJson(
                                    displayName = "Old Name",
                                    description = "Old Bio",
                                    avatar = "https://cdn.bsky.app/avatar.jpg",
                                    banner = null,
                                ),
                            )
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            val body = request.jsonBody()
                            putBodies += body
                            val swap = body["swapRecord"]?.jsonPrimitive?.content
                            if (swap != currentServerCid) {
                                respondJson(
                                    body = """{"error":"InvalidSwap","message":"Expected $currentServerCid got $swap"}""",
                                    status = HttpStatusCode.BadRequest,
                                )
                            } else {
                                currentServerCid = "bafy-c${nextCidCounter++}"
                                respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"$currentServerCid"}""")
                            }
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine, onProfileUpdated = { refreshCalls += 1 })
            // Both drafts loaded while server is still at bafy-c0 (simulating reopening editor while save #1 is in flight).
            val draft1 = editor.loadDraft()
            val draft2 = editor.loadDraft()

            // Save #1 updates bio and removes avatar.
            editor.saveProfile(
                draft = draft1,
                submission =
                    AccountProfileSubmission(
                        displayName = "Old Name",
                        bio = "Bio From Save 1",
                        avatar = ProfileImageChange.Remove,
                    ),
            )
            // Save #2 (from stale draft2) only updates displayName; bio stays "Old Bio" and avatar stays Unchanged.
            editor.saveProfile(
                draft = draft2,
                submission =
                    AccountProfileSubmission(
                        displayName = "Name From Save 2",
                        bio = "Old Bio",
                        avatar = ProfileImageChange.Unchanged,
                    ),
            )

            assertEquals(2, putBodies.size)
            assertEquals("bafy-c0", putBodies[0].getValue("swapRecord").jsonPrimitive.content)
            assertEquals("bafy-c1", putBodies[1].getValue("swapRecord").jsonPrimitive.content)

            val secondRecord = putBodies[1].getValue("record").jsonObject
            assertEquals("Name From Save 2", secondRecord.getValue("displayName").jsonPrimitive.content)
            assertEquals("Bio From Save 1", secondRecord.getValue("description").jsonPrimitive.content)
            assertFalse(secondRecord.containsKey("avatar"))
            assertEquals(pinnedPost, secondRecord["pinnedPost"])
            assertEquals(2, refreshCalls)
        }

    @Test
    fun consecutiveSavesFromAfterSaveChainReconcileAcrossMultipleRevisions() =
        runTest {
            val rawRecord =
                buildJsonObject {
                    put("\$type", JsonPrimitive("app.bsky.actor.profile"))
                    put("displayName", JsonPrimitive("Old"))
                    put("description", JsonPrimitive("Old Bio"))
                }

            val putBodies = mutableListOf<JsonObject>()
            var currentServerCid = "bafy-c0"
            var nextCidCounter = 1
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "$currentServerCid",
                                  "value": $rawRecord
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Old", description = "Old Bio", avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            val body = request.jsonBody()
                            putBodies += body
                            val swap = body["swapRecord"]?.jsonPrimitive?.content
                            assertEquals(currentServerCid, swap)
                            currentServerCid = "bafy-c${nextCidCounter++}"
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"$currentServerCid"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine)
            val draft0 = editor.loadDraft()

            // Save #1: displayName "Old" -> "Name 1"
            editor.saveProfile(
                draft = draft0,
                submission = AccountProfileSubmission(displayName = "Name 1", bio = "Old Bio"),
            )

            // Simulates AccountEditFormSession.afterSave(): updated slot values, original opaqueState (bafy-c0).
            val draft1 =
                draft0.copy(
                    displayName = draft0.displayName?.copy(value = "Name 1"),
                )
            // Save #2: bio "Old Bio" -> "Bio 2"
            editor.saveProfile(
                draft = draft1,
                submission = AccountProfileSubmission(displayName = "Name 1", bio = "Bio 2"),
            )

            // Save #3: displayName reverted "Name 1" -> "Old", still carrying original opaqueState (bafy-c0).
            val draft2 =
                draft1.copy(
                    bio = draft1.bio?.copy(value = "Bio 2"),
                )
            editor.saveProfile(
                draft = draft2,
                submission = AccountProfileSubmission(displayName = "Old", bio = "Bio 2"),
            )

            assertEquals(3, putBodies.size)
            assertEquals("bafy-c0", putBodies[0].getValue("swapRecord").jsonPrimitive.content)
            assertEquals("bafy-c1", putBodies[1].getValue("swapRecord").jsonPrimitive.content)
            assertEquals("bafy-c2", putBodies[2].getValue("swapRecord").jsonPrimitive.content)

            val record2 = putBodies[1].getValue("record").jsonObject
            assertEquals("Name 1", record2.getValue("displayName").jsonPrimitive.content)
            assertEquals("Bio 2", record2.getValue("description").jsonPrimitive.content)

            val record3 = putBodies[2].getValue("record").jsonObject
            assertEquals("Old", record3.getValue("displayName").jsonPrimitive.content)
            assertEquals("Bio 2", record3.getValue("description").jsonPrimitive.content)
        }

    @Test
    fun brandNewAccountConsecutiveSavesReconcileFromNullSwapCidToCreatedCid() =
        runTest {
            val putBodies = mutableListOf<JsonObject>()
            var currentServerCid: String? = null
            var nextCidCounter = 1
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                body = """{"error":"RecordNotFound","message":"Could not locate record"}""",
                                status = HttpStatusCode.BadRequest,
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = null, description = null, avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            val body = request.jsonBody()
                            putBodies += body
                            assertEquals(currentServerCid, body["swapRecord"]?.jsonPrimitive?.content)
                            currentServerCid = "bafy-new-${nextCidCounter++}"
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"$currentServerCid"}""")
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine)
            val draft1 = editor.loadDraft()
            val draft2 = editor.loadDraft()

            editor.saveProfile(
                draft = draft1,
                submission = AccountProfileSubmission(displayName = "Alice", bio = ""),
            )
            editor.saveProfile(
                draft = draft2,
                submission = AccountProfileSubmission(displayName = "", bio = "Hello Bluesky"),
            )

            assertEquals(2, putBodies.size)
            assertNull(putBodies[0]["swapRecord"])
            assertEquals("bafy-new-1", putBodies[1].getValue("swapRecord").jsonPrimitive.content)
            val secondRecord = putBodies[1].getValue("record").jsonObject
            assertEquals("Alice", secondRecord.getValue("displayName").jsonPrimitive.content)
            assertEquals("Hello Bluesky", secondRecord.getValue("description").jsonPrimitive.content)
        }

    @Test
    fun externalEditAfterLocalSaveStillFailsWithInvalidSwapAndClearsLineage() =
        runTest {
            val putSwapCids = mutableListOf<String?>()
            var currentServerCid = "bafy-c0"
            var refreshCalls = 0
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "$currentServerCid",
                                  "value": {"${'$'}type": "app.bsky.actor.profile", "displayName": "Old"}
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Old", description = null, avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            val body = request.jsonBody()
                            val swap = body["swapRecord"]?.jsonPrimitive?.content
                            putSwapCids += swap
                            if (swap != currentServerCid) {
                                respondJson(
                                    body = """{"error":"InvalidSwap","message":"Concurrent external edit"}""",
                                    status = HttpStatusCode.BadRequest,
                                )
                            } else {
                                currentServerCid = "bafy-c1"
                                respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"$currentServerCid"}""")
                            }
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine, onProfileUpdated = { refreshCalls += 1 })
            val draft1 = editor.loadDraft()
            val draft2 = editor.loadDraft()

            // Save #1 succeeds locally: bafy-c0 -> bafy-c1
            editor.saveProfile(draft1, AccountProfileSubmission(displayName = "Local 1"))
            assertEquals(1, refreshCalls)

            // Genuinely external client edits the record on the server: bafy-c1 -> bafy-external
            currentServerCid = "bafy-external"

            // Save #2 reconciles to bafy-c1, sends swapRecord=bafy-c1, and MUST fail with InvalidSwap.
            val error =
                assertFailsWith<AtpException> {
                    editor.saveProfile(draft2, AccountProfileSubmission(displayName = "Local 2"))
                }
            assertEquals("InvalidSwap", error.error?.error)
            assertEquals(listOf<String?>("bafy-c0", "bafy-c1"), putSwapCids)
            assertEquals(1, refreshCalls)

            // Lineage was cleared after InvalidSwap, so another stale draft2 save does not keep trying bafy-c1.
            assertFailsWith<AtpException> {
                editor.saveProfile(draft2, AccountProfileSubmission(displayName = "Local 3"))
            }
            assertEquals(listOf<String?>("bafy-c0", "bafy-c1", "bafy-c0"), putSwapCids)
        }

    @Test
    fun loadDraftObservingExternalRevisionClearsStaleLineage() =
        runTest {
            val putSwapCids = mutableListOf<String?>()
            var currentServerCid = "bafy-c0"
            val engine =
                MockEngine { request ->
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" -> {
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "$currentServerCid",
                                  "value": {"${'$'}type": "app.bsky.actor.profile", "displayName": "Old"}
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/app.bsky.actor.getProfile" -> {
                            respondJson(profileJson(displayName = "Old", description = null, avatar = null, banner = null))
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            val body = request.jsonBody()
                            val swap = body["swapRecord"]?.jsonPrimitive?.content
                            putSwapCids += swap
                            if (swap != currentServerCid) {
                                respondJson(
                                    body = """{"error":"InvalidSwap","message":"Stale swap"}""",
                                    status = HttpStatusCode.BadRequest,
                                )
                            } else {
                                currentServerCid = "bafy-c1"
                                respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"$currentServerCid"}""")
                            }
                        }

                        else -> {
                            error("Unexpected request: ${request.url.encodedPath}")
                        }
                    }
                }

            val editor = createEditor(engine)
            val draft1 = editor.loadDraft()
            val staleDraft = editor.loadDraft()

            editor.saveProfile(draft1, AccountProfileSubmission(displayName = "Local 1"))

            // External edit happens, and a fresh loadDraft observes it.
            currentServerCid = "bafy-external"
            val freshDraft = editor.loadDraft()
            assertEquals("bafy-external", freshDraft.revision)

            // Stale draft from bafy-c0 must no longer reconcile to bafy-c1.
            assertFailsWith<AtpException> {
                editor.saveProfile(staleDraft, AccountProfileSubmission(displayName = "Stale Edit"))
            }
            assertEquals(listOf<String?>("bafy-c0", "bafy-c0"), putSwapCids)
        }

    private fun createEditor(
        engine: MockEngine,
        imageCompressor: ImageCompressor = noOpCompressor,
        onProfileUpdated: suspend () -> Unit = {},
    ): BlueskyAccountProfileEditor {
        val client = HttpClient(engine)
        val api = XrpcBlueskyApi(client)
        return BlueskyAccountProfileEditor(
            accountKey = accountKey,
            getService = { api },
            imageCompressor = imageCompressor,
            onProfileUpdated = onProfileUpdated,
        )
    }

    private fun profileJson(
        displayName: String?,
        description: String?,
        avatar: String?,
        banner: String?,
    ): String =
        buildJsonObject {
            put("did", JsonPrimitive(did))
            put("handle", JsonPrimitive("alice.bsky.social"))
            displayName?.let { put("displayName", JsonPrimitive(it)) }
            description?.let { put("description", JsonPrimitive(it)) }
            avatar?.let { put("avatar", JsonPrimitive(it)) }
            banner?.let { put("banner", JsonPrimitive(it)) }
        }.toString()

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(
        content = body,
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )

    private fun io.ktor.client.request.HttpRequestData.jsonBody(): JsonObject {
        val content = body as TextContent
        return json.parseToJsonElement(content.text).jsonObject
    }
}
