package dev.dimension.flare.data.datasource.xqt

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.FileType
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.xqt.XQT_JSON
import dev.dimension.flare.data.network.xqt.api.createUserApi
import dev.dimension.flare.data.network.xqt.api.createV11PostApi
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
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
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class XQTAccountProfileEditorUploadJvmTest {
    private val accountKey = MicroBlogKey("44196397", "x.com")
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private val gifHeader = "GIF89a".encodeToByteArray()

    @Test
    fun saveProfileUploadsAvatarRemovesBannerAndTogglesProtectedInSequence() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val compressedAvatar = pngHeader + byteArrayOf(10, 11, 12, 13)
            val compressorCalls = mutableListOf<Pair<Long, Pair<Int, Int>>>()
            val compressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray {
                        compressorCalls += maxSize to maxDimensions
                        return compressedAvatar
                    }
                }

            val events = mutableListOf<String>()
            var avatarParams: Parameters? = null
            var settingsParams: Parameters? = null
            val client =
                newClient(
                    MockEngine { request ->
                        assertEquals(HttpMethod.Post, request.method)
                        events += request.url.encodedPath
                        when (request.url.encodedPath) {
                            "/1.1/account/update_profile_image.json" -> {
                                avatarParams = request.formParams()
                                respondJson("""{"id_str":"44196397"}""")
                            }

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
                createEditor(
                    client = client,
                    imageCompressor = compressor,
                    onProfileUpdated = { events += "refresh" },
                ).saveProfile(
                    draft = AccountProfileDraft(),
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                            banner = ProfileImageChange.Remove,
                            fieldValues = mapOf("protected" to AccountEditFieldValue.Toggle(true)),
                        ),
                )

                assertEquals(
                    listOf(
                        "/1.1/account/update_profile_image.json",
                        "/1.1/account/remove_profile_banner.json",
                        "/1.1/account/settings.json",
                        "refresh",
                    ),
                    events,
                )
                assertEquals(
                    listOf((2L * 1024 * 1024) to (1024 to 1024)),
                    compressorCalls,
                )
                val encodedImage = assertNotNull(avatarParams?.get("image"))
                assertContentEquals(compressedAvatar, Base64.decode(encodedImage))
                assertEquals("true", settingsParams?.get("protected"))
            } finally {
                client.close()
                avatarFile.delete()
            }
        }

    @Test
    fun saveProfileUploadsCompressedBannerAsBase64() =
        runTest {
            val bannerFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(4, 5, 6))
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
            var bannerParams: Parameters? = null
            val client =
                newClient(
                    MockEngine { request ->
                        assertEquals(HttpMethod.Post, request.method)
                        events += request.url.encodedPath
                        assertEquals("/1.1/account/update_profile_banner.json", request.url.encodedPath)
                        bannerParams = request.formParams()
                        respond("", HttpStatusCode.Created)
                    },
                )

            try {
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

                assertEquals(
                    listOf("/1.1/account/update_profile_banner.json", "refresh"),
                    events,
                )
                assertEquals(
                    listOf((5L * 1024 * 1024) to (2048 to 1024)),
                    compressorCalls,
                )
                val encodedBanner = assertNotNull(bannerParams?.get("banner"))
                assertContentEquals(compressedBanner, Base64.decode(encodedBanner))
            } finally {
                client.close()
                bannerFile.delete()
            }
        }

    @Test
    fun saveProfileRejectsInvalidBannerBeforeAnyHttpMutation() =
        runTest {
            val validAvatar = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val invalidBanner = createTempFile("banner-", ".mp4", byteArrayOf(0, 0, 0, 20) + "ftypisom".encodeToByteArray())
            var refreshed = false
            val requests = mutableListOf<String>()
            val client =
                newClient(
                    MockEngine { request ->
                        requests += request.url.encodedPath
                        error("No HTTP request should be sent when any image fails validation")
                    },
                )

            try {
                assertFailsWith<IllegalArgumentException> {
                    createEditor(
                        client = client,
                        onProfileUpdated = { refreshed = true },
                    ).saveProfile(
                        draft = AccountProfileDraft(),
                        submission =
                            AccountProfileSubmission(
                                bio = "Should not be sent",
                                avatar = ProfileImageChange.Upload(FileItem(validAvatar, name = "avatar.png", type = FileType.Image)),
                                banner = ProfileImageChange.Upload(FileItem(invalidBanner, name = "clip.mp4", type = FileType.Video)),
                            ),
                    )
                }

                assertTrue(requests.isEmpty())
                assertFalse(refreshed)
            } finally {
                client.close()
                validAvatar.delete()
                invalidBanner.delete()
            }
        }

    @Test
    fun saveProfileRejectsOversizedAvatarAndBannerAfterCompressionBeforeAnyHttpMutation() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val bannerFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(4, 5, 6))
            val oversizedAvatar = pngHeader + ByteArray(2 * 1024 * 1024)
            val oversizedBanner = pngHeader + ByteArray(5 * 1024 * 1024)
            val requests = mutableListOf<String>()
            var refreshed = false
            val client =
                newClient(
                    MockEngine { request ->
                        requests += request.url.encodedPath
                        error("No HTTP request should be sent for oversized images")
                    },
                )

            try {
                assertFailsWith<IllegalArgumentException> {
                    createEditor(
                        client = client,
                        imageCompressor =
                            object : ImageCompressor {
                                override suspend fun compress(
                                    imageBytes: ByteArray,
                                    maxSize: Long,
                                    maxDimensions: Pair<Int, Int>,
                                ): ByteArray = oversizedAvatar
                            },
                        onProfileUpdated = { refreshed = true },
                    ).saveProfile(
                        draft = AccountProfileDraft(),
                        submission =
                            AccountProfileSubmission(
                                bio = "Should not be sent",
                                avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                            ),
                    )
                }

                assertFailsWith<IllegalArgumentException> {
                    createEditor(
                        client = client,
                        imageCompressor =
                            object : ImageCompressor {
                                override suspend fun compress(
                                    imageBytes: ByteArray,
                                    maxSize: Long,
                                    maxDimensions: Pair<Int, Int>,
                                ): ByteArray = oversizedBanner
                            },
                        onProfileUpdated = { refreshed = true },
                    ).saveProfile(
                        draft = AccountProfileDraft(),
                        submission =
                            AccountProfileSubmission(
                                bio = "Should not be sent",
                                banner = ProfileImageChange.Upload(FileItem(bannerFile, name = "banner.png", type = FileType.Image)),
                            ),
                    )
                }

                assertTrue(requests.isEmpty())
                assertFalse(refreshed)
            } finally {
                client.close()
                avatarFile.delete()
                bannerFile.delete()
            }
        }

    @Test
    fun saveProfileSkipsCompressionForGifAndEnforcesByteLimit() =
        runTest {
            val validGifBytes = gifHeader + byteArrayOf(1, 2, 3, 4)
            val validGif = createTempFile("avatar-", ".gif", validGifBytes)
            val oversizedGif = createTempFile("avatar-big-", ".gif", gifHeader + ByteArray(2 * 1024 * 1024))
            var compressorCalled = false
            val compressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray {
                        compressorCalled = true
                        return imageBytes
                    }
                }

            var uploadedImage: String? = null
            val requests = mutableListOf<String>()
            val client =
                newClient(
                    MockEngine { request ->
                        requests += request.url.encodedPath
                        uploadedImage = request.formParams()["image"]
                        respondJson("""{"id_str":"44196397"}""")
                    },
                )

            try {
                val editor = createEditor(client = client, imageCompressor = compressor)
                editor.saveProfile(
                    draft = AccountProfileDraft(),
                    submission =
                        AccountProfileSubmission(
                            avatar = ProfileImageChange.Upload(FileItem(validGif, name = "avatar.gif", type = FileType.Image)),
                        ),
                )

                assertFalse(compressorCalled)
                assertEquals(listOf("/1.1/account/update_profile_image.json"), requests)
                assertContentEquals(validGifBytes, Base64.decode(assertNotNull(uploadedImage)))

                requests.clear()
                assertFailsWith<IllegalArgumentException> {
                    editor.saveProfile(
                        draft = AccountProfileDraft(),
                        submission =
                            AccountProfileSubmission(
                                bio = "Should not be sent",
                                avatar = ProfileImageChange.Upload(FileItem(oversizedGif, name = "big.gif", type = FileType.Image)),
                            ),
                    )
                }
                assertTrue(requests.isEmpty())
            } finally {
                client.close()
                validGif.delete()
                oversizedGif.delete()
            }
        }

    @Test
    fun saveProfilePartialFailureOnAvatarUploadRefreshesCacheAndThrowsStepError() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(7, 8, 9))
            val events = mutableListOf<String>()
            val client =
                newClient(
                    MockEngine { request ->
                        events += request.url.encodedPath
                        when (request.url.encodedPath) {
                            "/1.1/account/update_profile.json" -> {
                                respondJson("""{"id_str":"44196397"}""")
                            }

                            "/1.1/account/update_profile_image.json" -> {
                                respondJson(
                                    """{"errors":[{"code":131,"message":"Upload exploded"}]}""",
                                    HttpStatusCode.InternalServerError,
                                )
                            }

                            else -> {
                                error("Unexpected endpoint: ${request.url.encodedPath}")
                            }
                        }
                    },
                )

            try {
                val error =
                    assertFailsWith<IllegalStateException> {
                        createEditor(
                            client = client,
                            onProfileUpdated = { events += "refresh" },
                        ).saveProfile(
                            draft = AccountProfileDraft(),
                            submission =
                                AccountProfileSubmission(
                                    bio = "Updated bio",
                                    avatar = ProfileImageChange.Upload(FileItem(avatarFile, name = "avatar.png", type = FileType.Image)),
                                    banner = ProfileImageChange.Remove,
                                ),
                        )
                    }

                assertContains(error.message.orEmpty(), "500")
                assertContains(error.message.orEmpty(), "Upload exploded")
                assertEquals(
                    listOf(
                        "/1.1/account/update_profile.json",
                        "/1.1/account/update_profile_image.json",
                        "refresh",
                    ),
                    events,
                )
            } finally {
                client.close()
                avatarFile.delete()
            }
        }

    @Test
    fun saveProfileCompressesHeicAvatarToJpegBeforeUpload() =
        runTest {
            val heicBytes = byteArrayOf(0, 0, 0, 24) + "ftypheic".encodeToByteArray() + byteArrayOf(1, 2, 3, 4)
            val jpegOutput = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xe0.toByte(), 1, 2, 3, 4)
            val heicFile = createTempFile("avatar-", ".heic", heicBytes)
            var avatarParams: Parameters? = null
            val client =
                newClient(
                    MockEngine { request ->
                        assertEquals("/1.1/account/update_profile_image.json", request.url.encodedPath)
                        avatarParams = request.formParams()
                        respondJson("""{"id_str":"44196397"}""")
                    },
                )

            try {
                createEditor(
                    client = client,
                    imageCompressor =
                        object : ImageCompressor {
                            override suspend fun compress(
                                imageBytes: ByteArray,
                                maxSize: Long,
                                maxDimensions: Pair<Int, Int>,
                            ): ByteArray = jpegOutput
                        },
                ).saveProfile(
                    draft = AccountProfileDraft(),
                    submission =
                        AccountProfileSubmission(
                            avatar =
                                ProfileImageChange.Upload(
                                    FileItem(heicFile, name = "photo.heic", type = FileType.Image, mimeType = "image/heic"),
                                ),
                        ),
                )

                val encoded = assertNotNull(avatarParams?.get("image"))
                assertContentEquals(jpegOutput, Base64.decode(encoded))
            } finally {
                client.close()
                heicFile.delete()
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

    private object PassthroughImageCompressor : ImageCompressor {
        override suspend fun compress(
            imageBytes: ByteArray,
            maxSize: Long,
            maxDimensions: Pair<Int, Int>,
        ): ByteArray = imageBytes
    }
}
