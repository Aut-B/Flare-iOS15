package dev.dimension.flare.data.datasource.bluesky

import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.FileType
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.TextContent
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.christian.ozone.XrpcBlueskyApi
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BlueskyAccountProfileEditorUploadJvmTest {
    private val did = "did:plc:alice"
    private val accountKey = MicroBlogKey(did, "bsky.social")
    private val json = Json { ignoreUnknownKeys = true }
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private val gifHeader = "GIF89a".encodeToByteArray()

    @Test
    fun saveProfileCompressesUploadsAvatarAndBannerPreservesUnknownFieldsAndUsesSwapRecord() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val bannerFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(4, 5, 6))
            val compressedAvatar = pngHeader + byteArrayOf(10, 11, 12, 13)
            val compressedBanner = pngHeader + byteArrayOf(20, 21, 22, 23, 24)
            val compressorCalls = mutableListOf<Pair<Long, Pair<Int, Int>>>()
            val compressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray {
                        compressorCalls += maxSize to maxDimensions
                        return if (imageBytes.contentEquals(avatarFile.readBytes())) {
                            compressedAvatar
                        } else {
                            compressedBanner
                        }
                    }
                }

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

            val uploadedBytes = mutableListOf<ByteArray>()
            val events = mutableListOf<String>()
            var putBody: JsonObject? = null
            var uploadIndex = 0
            val engine =
                MockEngine { request ->
                    events += "${request.method.value} ${request.url.encodedPath}"
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" ->
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": {
                                    "${'$'}type": "app.bsky.actor.profile",
                                    "displayName": "Old",
                                    "description": "Bio",
                                    "pinnedPost": $pinnedPost,
                                    "labels": $labels,
                                    "createdAt": "2024-01-01T00:00:00Z"
                                  }
                                }
                                """.trimIndent(),
                            )

                        "/xrpc/app.bsky.actor.getProfile" ->
                            respondJson(
                                """
                                {
                                  "did": "$did",
                                  "handle": "alice.bsky.social",
                                  "displayName": "Old",
                                  "description": "Bio",
                                  "avatar": "https://cdn.bsky.app/old-avatar.jpg",
                                  "banner": "https://cdn.bsky.app/old-banner.jpg"
                                }
                                """.trimIndent(),
                            )

                        "/xrpc/com.atproto.repo.uploadBlob" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            val bytes = request.readBodyBytes()
                            uploadedBytes += bytes
                            val cid = if (uploadIndex++ == 0) "bafkrei-avatar-new" else "bafkrei-banner-new"
                            respondJson(
                                """
                                {
                                  "blob": {
                                    "${'$'}type": "blob",
                                    "ref": {"${'$'}link": "$cid"},
                                    "mimeType": "image/png",
                                    "size": ${bytes.size}
                                  }
                                }
                                """.trimIndent(),
                            )
                        }

                        "/xrpc/com.atproto.repo.putRecord" -> {
                            assertEquals(HttpMethod.Post, request.method)
                            putBody = request.jsonBody()
                            respondJson("""{"uri":"at://$did/app.bsky.actor.profile/self","cid":"bafy-new"}""")
                        }

                        else -> error("Unexpected request: ${request.url.encodedPath}")
                    }
                }

            try {
                HttpClient(engine).use { client ->
                    val api = XrpcBlueskyApi(client)
                    val editor =
                        BlueskyAccountProfileEditor(
                            accountKey = accountKey,
                            getService = { api },
                            imageCompressor = compressor,
                            onProfileUpdated = { events += "refresh" },
                        )
                    val draft = editor.loadDraft()
                    events.clear()

                    editor.saveProfile(
                        draft = draft,
                        submission =
                            AccountProfileSubmission(
                                displayName = "New",
                                avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                                banner = ProfileImageChange.Upload(FileItem(bannerFile, name = "banner.png", type = FileType.Image)),
                            ),
                    )
                }

                assertEquals(
                    listOf(
                        (950L * 1024) to (2000 to 2000),
                        (950L * 1024) to (2000 to 2000),
                    ),
                    compressorCalls,
                )
                assertEquals(2, uploadedBytes.size)
                assertContentEquals(compressedAvatar, uploadedBytes[0])
                assertContentEquals(compressedBanner, uploadedBytes[1])
                assertEquals(
                    listOf(
                        "POST /xrpc/com.atproto.repo.uploadBlob",
                        "POST /xrpc/com.atproto.repo.uploadBlob",
                        "POST /xrpc/com.atproto.repo.putRecord",
                        "refresh",
                    ),
                    events,
                )

                val body = assertNotNull(putBody)
                assertEquals("bafy-old", body.getValue("swapRecord").jsonPrimitive.content)
                val written = body.getValue("record").jsonObject
                assertEquals("app.bsky.actor.profile", written.getValue("\$type").jsonPrimitive.content)
                assertEquals("New", written.getValue("displayName").jsonPrimitive.content)
                assertEquals("Bio", written.getValue("description").jsonPrimitive.content)
                assertEquals(pinnedPost, written["pinnedPost"])
                assertEquals(labels, written["labels"])
                assertEquals("2024-01-01T00:00:00Z", written.getValue("createdAt").jsonPrimitive.content)

                val avatarBlob = written.getValue("avatar").jsonObject
                assertEquals("blob", avatarBlob.getValue("\$type").jsonPrimitive.content)
                assertEquals("bafkrei-avatar-new", avatarBlob.getValue("ref").jsonObject.getValue("\$link").jsonPrimitive.content)
                assertEquals("image/png", avatarBlob.getValue("mimeType").jsonPrimitive.content)
                assertEquals(compressedAvatar.size.toString(), avatarBlob.getValue("size").jsonPrimitive.content)

                val bannerBlob = written.getValue("banner").jsonObject
                assertEquals("blob", bannerBlob.getValue("\$type").jsonPrimitive.content)
                assertEquals("bafkrei-banner-new", bannerBlob.getValue("ref").jsonObject.getValue("\$link").jsonPrimitive.content)
                assertEquals("image/png", bannerBlob.getValue("mimeType").jsonPrimitive.content)
                assertEquals(compressedBanner.size.toString(), bannerBlob.getValue("size").jsonPrimitive.content)
            } finally {
                avatarFile.delete()
                bannerFile.delete()
            }
        }

    @Test
    fun invalidBannerAbortsBeforeUploadingValidAvatarOrPuttingRecord() =
        runTest {
            val avatarBytes = pngHeader + byteArrayOf(1, 2, 3)
            val avatarFile = createTempFile("avatar-", ".png", avatarBytes)
            val gifBannerFile = createTempFile("banner-", ".gif", gifHeader + byteArrayOf(0, 0, 0))
            val oversizedBannerFile = createTempFile("banner-large-", ".png", pngHeader + byteArrayOf(1))
            val videoBannerFile = createTempFile("banner-", ".mp4", byteArrayOf(0, 0, 0, 20) + "ftypmp42".encodeToByteArray())
            val emptyBannerFile = createTempFile("banner-empty-", ".png", byteArrayOf())

            val networkCallsAfterLoad = mutableListOf<String>()
            var loaded = false
            val engine =
                MockEngine { request ->
                    if (loaded) {
                        networkCallsAfterLoad += "${request.method.value} ${request.url.encodedPath}"
                    }
                    when (request.url.encodedPath) {
                        "/xrpc/com.atproto.repo.getRecord" ->
                            respondJson(
                                """
                                {
                                  "uri": "at://$did/app.bsky.actor.profile/self",
                                  "cid": "bafy-old",
                                  "value": {"${'$'}type": "app.bsky.actor.profile", "displayName": "Old"}
                                }
                                """.trimIndent(),
                            )

                        "/xrpc/app.bsky.actor.getProfile" ->
                            respondJson("""{"did":"$did","handle":"alice.bsky.social","displayName":"Old"}""")

                        else -> error("Unexpected request: ${request.url.encodedPath}")
                    }
                }
            val selectiveCompressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray =
                        if (imageBytes.contentEquals(avatarBytes)) {
                            avatarBytes
                        } else {
                            ByteArray((950 * 1024) + 1)
                        }
                }

            try {
                HttpClient(engine).use { client ->
                    val api = XrpcBlueskyApi(client)
                    val editor =
                        BlueskyAccountProfileEditor(
                            accountKey = accountKey,
                            getService = { api },
                            imageCompressor = selectiveCompressor,
                            onProfileUpdated = { networkCallsAfterLoad += "refresh" },
                        )
                    val draft = editor.loadDraft()
                    loaded = true

                    val invalidBanners =
                        listOf(
                            FileItem(gifBannerFile, name = "banner.gif", type = FileType.Image),
                            FileItem(videoBannerFile, name = "banner.mp4", type = FileType.Video),
                            FileItem(emptyBannerFile, name = "banner.png", type = FileType.Image),
                            FileItem(oversizedBannerFile, name = "banner-large.png", type = FileType.Image),
                        )

                    for (invalidBanner in invalidBanners) {
                        val error =
                            assertFailsWith<IllegalArgumentException> {
                                editor.saveProfile(
                                    draft = draft,
                                    submission =
                                        AccountProfileSubmission(
                                            avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                                            banner = ProfileImageChange.Upload(invalidBanner),
                                        ),
                                )
                            }
                        assertTrue(error.message.orEmpty().isNotBlank())
                        assertTrue(networkCallsAfterLoad.isEmpty(), "Expected no upload/put/refresh for ${invalidBanner.name}, got $networkCallsAfterLoad")
                    }
                }
            } finally {
                avatarFile.delete()
                gifBannerFile.delete()
                oversizedBannerFile.delete()
                videoBannerFile.delete()
                emptyBannerFile.delete()
            }
        }

    private fun createTempFile(
        prefix: String,
        suffix: String,
        bytes: ByteArray,
    ): File = Files.createTempFile(prefix, suffix).toFile().apply { writeBytes(bytes) }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondJson(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = respond(
        content = body,
        status = status,
        headers = headersOf(HttpHeaders.ContentType, "application/json"),
    )

    private suspend fun HttpRequestData.readBodyBytes(): ByteArray =
        when (val content = body) {
            is OutgoingContent.ByteArrayContent -> content.bytes()
            is OutgoingContent.WriteChannelContent ->
                coroutineScope {
                    val channel = ByteChannel(autoFlush = true)
                    val job =
                        launch {
                            content.writeTo(channel)
                            channel.close()
                        }
                    val bytes = channel.readBuffer().readByteArray()
                    job.join()
                    bytes
                }
            else -> error("Unsupported request body: ${content::class}")
        }

    private fun HttpRequestData.jsonBody(): JsonObject {
        val content = body as TextContent
        return json.parseToJsonElement(content.text).jsonObject
    }
}
