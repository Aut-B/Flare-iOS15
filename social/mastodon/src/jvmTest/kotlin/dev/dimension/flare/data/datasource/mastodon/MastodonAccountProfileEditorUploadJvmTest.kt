package dev.dimension.flare.data.datasource.mastodon

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.FileType
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.mastodon.api.AccountResources
import dev.dimension.flare.data.network.mastodon.api.createAccountResources
import dev.dimension.flare.data.network.mastodon.installMastodonErrorHandler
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.readByteArray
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

class MastodonAccountProfileEditorUploadJvmTest {
    private val host = "example.social"
    private val accountKey = MicroBlogKey("42", host)
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)

    @Test
    fun saveProfileUploadsCompressedAvatarAndBannerAndUpdatesProfileCallback() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 1, 1))
            val bannerFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(2, 2, 2))
            val compressedAvatar = pngHeader + byteArrayOf(10, 11, 12)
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
                        return when (maxDimensions) {
                            1024 to 1024 -> compressedAvatar
                            2048 to 1024 -> compressedBanner
                            else -> error("Unexpected compression dimensions: $maxDimensions")
                        }
                    }
                }

            var capturedParts: List<MultipartPart> = emptyList()
            val requests = mutableListOf<String>()
            var updatedProfile: UiProfile? = null
            val engine =
                MockEngine { request ->
                    requests += "${request.method.value} ${request.url.encodedPath}"
                    assertEquals(HttpMethod.Patch, request.method)
                    assertEquals("/api/v1/accounts/update_credentials", request.url.encodedPath)
                    capturedParts = request.multipartParts()
                    respond(
                        content =
                            """
                            {
                              "id": "42",
                              "username": "alice",
                              "acct": "alice",
                              "display_name": "Alice Uploaded",
                              "avatar": "https://$host/uploaded-avatar.png",
                              "header": "https://$host/uploaded-header.png"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = Headers.build { append(HttpHeaders.ContentType, "application/json") },
                    )
                }

            try {
                newClient(engine).use { client ->
                    editor(client, compressor, onProfileUpdated = { updatedProfile = it }).saveProfile(
                        draft = AccountProfileDraft(),
                        submission =
                            AccountProfileSubmission(
                                avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                                banner = ProfileImageChange.Upload(FileItem(bannerFile, name = "banner.png", type = FileType.Image)),
                                displayName = "Alice Uploaded",
                            ),
                    )
                }

                assertEquals(listOf("PATCH /api/v1/accounts/update_credentials"), requests)
                assertEquals(
                    listOf(
                        (2L * 1024 * 1024) to (1024 to 1024),
                        (2L * 1024 * 1024) to (2048 to 1024),
                    ),
                    compressorCalls,
                )

                val byName = capturedParts.associateBy { it.name }
                assertEquals("Alice Uploaded", byName["display_name"]?.text)

                val avatarPart = assertNotNull(byName["avatar"])
                assertEquals("avatar.png", avatarPart.filename)
                assertEquals("image/png", avatarPart.contentType)
                assertContentEquals(compressedAvatar, avatarPart.bytes)

                val headerPart = assertNotNull(byName["header"])
                assertEquals("banner.png", headerPart.filename)
                assertEquals("image/png", headerPart.contentType)
                assertContentEquals(compressedBanner, headerPart.bytes)

                val profile = assertNotNull(updatedProfile)
                assertEquals(accountKey, profile.key)
                assertEquals("Alice Uploaded", profile.name.raw)
                assertEquals("https://$host/uploaded-avatar.png", profile.avatar?.url)
                assertEquals("https://$host/uploaded-header.png", profile.banner?.url)
                assertEquals(ProxyRef.forAccount(accountKey), profile.avatar?.proxy)
            } finally {
                avatarFile.delete()
                bannerFile.delete()
            }
        }

    @Test
    fun saveProfileRejectsNonImageAvatarBeforeAnyDeleteOrPatch() =
        runTest {
            val videoFile = createTempFile("avatar-", ".mp4", byteArrayOf(0, 0, 0, 20) + "ftypisom".encodeToByteArray())
            val requests = mutableListOf<String>()
            var updated = false
            val engine =
                MockEngine { request ->
                    requests += "${request.method.value} ${request.url.encodedPath}"
                    error("No HTTP request should be sent for invalid upload")
                }

            try {
                newClient(engine).use { client ->
                    assertFailsWith<IllegalArgumentException> {
                        editor(client, PassthroughImageCompressor, onProfileUpdated = { updated = true }).saveProfile(
                            draft = AccountProfileDraft(),
                            submission =
                                AccountProfileSubmission(
                                    avatar = ProfileImageChange.Upload(FileItem(videoFile, name = "clip.mp4", type = FileType.Video)),
                                    banner = ProfileImageChange.Remove,
                                    displayName = "Should Not Send",
                                ),
                        )
                    }
                }

                assertTrue(requests.isEmpty())
                assertFalse(updated)
            } finally {
                videoFile.delete()
            }
        }

    @Test
    fun saveProfileRejectsOversizedBannerGifBeforeAnyDeleteOrPatch() =
        runTest {
            val oversizedGif = createTempFile("banner-", ".gif", "GIF89a".encodeToByteArray() + ByteArray(2 * 1024 * 1024))
            val requests = mutableListOf<String>()
            var updated = false
            val engine =
                MockEngine { request ->
                    requests += "${request.method.value} ${request.url.encodedPath}"
                    error("No HTTP request should be sent for oversized upload")
                }

            try {
                newClient(engine).use { client ->
                    assertFailsWith<IllegalArgumentException> {
                        editor(client, PassthroughImageCompressor, onProfileUpdated = { updated = true }).saveProfile(
                            draft = AccountProfileDraft(),
                            submission =
                                AccountProfileSubmission(
                                    avatar = ProfileImageChange.Remove,
                                    banner = ProfileImageChange.Upload(FileItem(oversizedGif, name = "anim.gif", type = FileType.Image)),
                                    displayName = "Should Not Send",
                                ),
                        )
                    }
                }

                assertTrue(requests.isEmpty())
                assertFalse(updated)
            } finally {
                oversizedGif.delete()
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
        imageCompressor: ImageCompressor,
        onProfileUpdated: suspend (UiProfile) -> Unit = {},
    ) = MastodonAccountProfileEditor(
        accountKey = accountKey,
        resources = accountResources(client),
        imageCompressor = imageCompressor,
        onProfileUpdated = onProfileUpdated,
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
