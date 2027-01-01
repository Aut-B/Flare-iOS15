package dev.dimension.flare.data.datasource.misskey

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.FileType
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.network.misskey.api.createAccountApi
import dev.dimension.flare.data.network.misskey.api.createDriveApi
import dev.dimension.flare.data.network.misskey.api.model.MisskeyException
import dev.dimension.flare.data.network.misskey.installMisskeyPlugins
import dev.dimension.flare.data.network.misskey.uploadDriveFile
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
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
import io.ktor.http.content.TextContent
import io.ktor.http.encodedPath
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MisskeyAccountProfileEditorUploadJvmTest {
    private val host = "misskey.test"
    private val accountKey = MicroBlogKey("me-id", host)
    private val accessToken = "test-token"
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    @Test
    fun saveProfileUploadsCompressedBannerToDriveAndSendsBannerId() =
        runTest {
            val bannerFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val compressedBanner = pngHeader + byteArrayOf(20, 21, 22, 23)
            val compressorCalls = mutableListOf<Pair<Long, Pair<Int, Int>>>()
            val compressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray {
                        compressorCalls += maxSize to maxDimensions
                        return compressedBanner
                    }
                }

            val events = mutableListOf<String>()
            var uploadParts: List<MultipartPart> = emptyList()
            var updateBody: JsonObject? = null
            val engine =
                MockEngine { request ->
                    events += "${request.method.value} ${request.url.encodedPath}"
                    assertEquals(HttpMethod.Post, request.method)
                    when (request.url.encodedPath) {
                        "/api/drive/files/create" -> {
                            uploadParts = request.multipartParts()
                            respondJson(
                                """
                                {
                                  "id": "drive-banner-123",
                                  "createdAt": "2026-01-01T00:00:00Z",
                                  "name": "banner.png",
                                  "type": "image/png",
                                  "md5": "abc",
                                  "size": ${compressedBanner.size},
                                  "isSensitive": false,
                                  "properties": {}
                                }
                                """.trimIndent(),
                            )
                        }
                        "/api/i/update" -> {
                            updateBody = request.jsonBody()
                            respondJson("""{ "id": "me-id" }""")
                        }
                        else -> error("Unexpected path: ${request.url.encodedPath}")
                    }
                }

            try {
                newClient(engine).use { client ->
                    createEditor(
                        client = client,
                        imageCompressor = compressor,
                        onProfileUpdated = { events += "refresh" },
                    ).saveProfile(
                        draft = AccountProfileDraft(),
                        submission =
                            AccountProfileSubmission(
                                banner = ProfileImageChange.Upload(FileItem(bannerFile, name = "banner.png", type = FileType.Image)),
                            ),
                    )
                }

                assertEquals(
                    listOf("POST /api/drive/files/create", "POST /api/i/update", "refresh"),
                    events,
                )
                assertEquals(
                    listOf(MISSKEY_BANNER_COMPRESSION.maxSizeBytes to (2048 to 1024)),
                    compressorCalls,
                )

                val byName = uploadParts.associateBy { it.name }
                assertEquals(accessToken, byName["i"]?.text)
                assertEquals("false", byName["isSensitive"]?.text)
                val filePart = assertNotNull(byName["file"])
                assertEquals("banner.png", filePart.filename)
                assertEquals("image/png", filePart.contentType)
                assertContentEquals(compressedBanner, filePart.bytes)

                assertEquals(
                    buildJsonObject {
                        put("bannerId", JsonPrimitive("drive-banner-123"))
                        put("i", JsonPrimitive(accessToken))
                    },
                    updateBody,
                )
            } finally {
                bannerFile.delete()
            }
        }

    @Test
    fun saveProfileRejectsInvalidBannerBeforeUploadingAvatarOrUpdatingProfile() =
        runTest {
            val validAvatar = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val invalidBanner = createTempFile("banner-", ".mp4", byteArrayOf(0, 0, 0, 20) + "ftypisom".encodeToByteArray())
            val requests = mutableListOf<String>()
            var refreshed = false
            val engine =
                MockEngine { request ->
                    requests += "${request.method.value} ${request.url.encodedPath}"
                    error("No HTTP request should be sent when any image fails validation")
                }

            try {
                newClient(engine).use { client ->
                    assertFailsWith<IllegalArgumentException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { refreshed = true },
                        ).saveProfile(
                            draft = AccountProfileDraft(),
                            submission =
                                AccountProfileSubmission(
                                    avatar = ProfileImageChange.Upload(FileItem(validAvatar, name = "avatar.png", type = FileType.Image)),
                                    banner = ProfileImageChange.Upload(FileItem(invalidBanner, name = "clip.mp4", type = FileType.Video)),
                                ),
                        )
                    }
                }

                assertTrue(requests.isEmpty())
                assertFalse(refreshed)
            } finally {
                validAvatar.delete()
                invalidBanner.delete()
            }
        }

    @Test
    fun saveProfileStopsBeforeUpdateWhenDriveUploadFails() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(4, 5, 6))
            val requests = mutableListOf<String>()
            var refreshed = false
            val engine =
                MockEngine { request ->
                    requests += "${request.method.value} ${request.url.encodedPath}"
                    respond(
                        content = """{"error":{"code":"INTERNAL_ERROR","message":"drive full","id":"err-drive"}}""",
                        status = HttpStatusCode.InternalServerError,
                        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
                    )
                }

            try {
                newClient(engine).use { client ->
                    assertFailsWith<MisskeyException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { refreshed = true },
                        ).saveProfile(
                            draft = AccountProfileDraft(),
                            submission =
                                AccountProfileSubmission(
                                    avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                                ),
                        )
                    }
                }

                assertEquals(listOf("POST /api/drive/files/create"), requests)
                assertFalse(refreshed)
            } finally {
                avatarFile.delete()
            }
        }

    private fun createTempFile(
        prefix: String,
        suffix: String,
        bytes: ByteArray,
    ): File =
        Files.createTempFile(prefix, suffix).toFile().also {
            it.writeBytes(bytes)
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
        imageCompressor: ImageCompressor = PassthroughImageCompressor,
        onProfileUpdated: suspend () -> Unit = {},
    ): MisskeyAccountProfileEditor {
        val ktorfit =
            ktorfit {
                baseUrl("https://$host/api/")
                httpClient(client)
                converterFactories(ResponseConverterFactory())
            }
        val accountApi = ktorfit.createAccountApi()
        val driveApi = ktorfit.createDriveApi()
        val tokenFlow = flowOf(accessToken)
        return MisskeyAccountProfileEditor(
            accountKey = accountKey,
            accountApi = accountApi,
            uploadDriveFile = { media -> driveApi.uploadDriveFile(media, tokenFlow) },
            imageCompressor = imageCompressor,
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
